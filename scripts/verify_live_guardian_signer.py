#!/usr/bin/env python3
"""Verify the live Guardian license signer and export its pinned public key for Android builds.

Only the public key is exported. The server private key is never fetched or written.
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time
from typing import Any

EXPECTED_PUBLIC_KEY_SHA256 = "626af64e80f01b925122945c4cc2c1f401553c452b7d37f6fcf37fdbb4b3b9ba"


class SignerReadinessError(RuntimeError):
    pass


def verify_live_signer(
    readiness: dict[str, Any],
    expected_fingerprint: str,
    output_dir: pathlib.Path,
    github_env: pathlib.Path | None = None,
    github_output: pathlib.Path | None = None,
    now: int | None = None,
) -> str:
    expected_status = {
        "ok": True,
        "service": "guardian-license-api",
        "database": "ready",
        "signer": "ready",
    }
    for key, value in expected_status.items():
        if readiness.get(key) != value:
            raise SignerReadinessError(f"Live Guardian readiness field {key!r} is not {value!r}.")

    public_key = readiness.get("signerPublicKey")
    reported_fingerprint = readiness.get("signerFingerprint")
    if not isinstance(public_key, str) or not public_key:
        raise SignerReadinessError("Live Guardian readiness does not expose its public signer key.")
    try:
        public_der = base64.b64decode(public_key, validate=True)
    except Exception as error:
        raise SignerReadinessError("Live Guardian signer public key is not valid base64 DER.") from error

    fingerprint = hashlib.sha256(public_der).hexdigest()
    if fingerprint != reported_fingerprint:
        raise SignerReadinessError("Live Guardian signer fingerprint metadata is inconsistent.")
    if fingerprint != expected_fingerprint:
        raise SignerReadinessError(
            f"Live Guardian signer fingerprint {fingerprint} does not match the pinned Android key."
        )

    proof = readiness.get("signerProof")
    if not isinstance(proof, dict):
        raise SignerReadinessError("Live Guardian readiness is missing its signer proof.")
    payload = proof.get("payload")
    signature = proof.get("signature")
    if not isinstance(payload, str) or not isinstance(signature, str):
        raise SignerReadinessError("Live Guardian signer proof is malformed.")

    parts = payload.split("\n")
    if (
        len(parts) != 3
        or parts[0] != "guardian-license-signer-proof-v1"
        or not parts[1].startswith("issuedAt=")
        or not parts[2].startswith("nonce=")
    ):
        raise SignerReadinessError("Live Guardian signer proof payload format is invalid.")
    try:
        issued_at = int(parts[1].removeprefix("issuedAt="))
    except ValueError as error:
        raise SignerReadinessError("Live Guardian signer proof timestamp is invalid.") from error
    nonce = parts[2].removeprefix("nonce=")
    current_time = int(time.time()) if now is None else now
    if issued_at <= 0 or abs(current_time - issued_at) > 300:
        raise SignerReadinessError("Live Guardian signer proof is stale.")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}", nonce):
        raise SignerReadinessError("Live Guardian signer proof nonce is invalid.")
    try:
        signature_bytes = base64.b64decode(signature, validate=True)
    except Exception as error:
        raise SignerReadinessError("Live Guardian signer proof signature is not valid base64.") from error

    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="guardian-signer-verify-", dir=output_dir) as temp:
        temp_dir = pathlib.Path(temp)
        public_der_path = temp_dir / "public.der"
        public_pem_path = temp_dir / "public.pem"
        signature_path = temp_dir / "proof.sig"
        payload_path = temp_dir / "proof.txt"
        public_der_path.write_bytes(public_der)
        signature_path.write_bytes(signature_bytes)
        payload_path.write_text(payload, encoding="utf-8")

        subprocess.run(
            ["openssl", "pkey", "-pubin", "-inform", "DER", "-in", str(public_der_path), "-out", str(public_pem_path)],
            check=True,
            capture_output=True,
        )
        key_info = subprocess.run(
            ["openssl", "pkey", "-pubin", "-in", str(public_pem_path), "-text", "-noout"],
            check=True,
            capture_output=True,
            text=True,
        ).stdout
        modulus = re.search(r"Public-Key: \((\d+) bit\)", key_info)
        if not modulus or int(modulus.group(1)) < 2048:
            raise SignerReadinessError("Live Guardian signer public key is weaker than RSA-2048.")
        verified = subprocess.run(
            [
                "openssl",
                "dgst",
                "-sha256",
                "-verify",
                str(public_pem_path),
                "-signature",
                str(signature_path),
                str(payload_path),
            ],
            check=False,
            capture_output=True,
            text=True,
        )
        if verified.returncode != 0:
            raise SignerReadinessError("Live Guardian RSA-SHA256 signer proof did not verify.")

    (output_dir / "guardian-license-live-signer-public-key.txt").write_text(public_key, encoding="ascii")
    (output_dir / "guardian-license-live-signer-fingerprint.txt").write_text(fingerprint, encoding="ascii")
    if github_env is not None:
        with github_env.open("a", encoding="utf-8") as env_file:
            env_file.write(f"GUARDIAN_LICENSE_PUBLIC_KEY={public_key}\n")
    if github_output is not None:
        with github_output.open("a", encoding="utf-8") as output_file:
            output_file.write("ready=true\n")
    return fingerprint


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--readiness-file", required=True, type=pathlib.Path)
    parser.add_argument("--output-dir", type=pathlib.Path)
    parser.add_argument("--github-env", type=pathlib.Path, default=os.environ.get("GITHUB_ENV"))
    parser.add_argument("--github-output", type=pathlib.Path, default=os.environ.get("GITHUB_OUTPUT"))
    parser.add_argument("--expected-fingerprint", default=EXPECTED_PUBLIC_KEY_SHA256)
    args = parser.parse_args()

    try:
        readiness = json.loads(args.readiness_file.read_text(encoding="utf-8"))
        output_dir = args.output_dir or args.readiness_file.parent
        github_env = args.github_env
        github_output = args.github_output
        fingerprint = verify_live_signer(
            readiness,
            args.expected_fingerprint,
            output_dir,
            github_env,
            github_output,
        )
    except (OSError, json.JSONDecodeError, SignerReadinessError, subprocess.CalledProcessError) as error:
        print(f"Guardian live signer verification failed: {error}", file=sys.stderr)
        return 1

    print(f"Verified live Guardian signer public key fingerprint: {fingerprint}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
