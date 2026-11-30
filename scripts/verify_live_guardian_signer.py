#!/usr/bin/env python3
"""Verify live Guardian RSA signer proof and export only its pinned public key."""
from __future__ import annotations
import argparse, base64, hashlib, json, os, pathlib, re, subprocess, sys, tempfile, time
from typing import Any

EXPECTED_PUBLIC_KEY_SHA256 = "626af64e80f01b925122945c4cc2c1f401553c452b7d37f6fcf37fdbb4b3b9ba"

class SignerReadinessError(RuntimeError): pass

def verify_live_signer(readiness: dict[str, Any], expected_fingerprint: str,
                       output_dir: pathlib.Path, github_env: pathlib.Path | None = None,
                       github_output: pathlib.Path | None = None, now: int | None = None) -> str:
    for key, value in {"ok": True, "service": "guardian-license-api", "database": "ready", "signer": "ready"}.items():
        if readiness.get(key) != value:
            raise SignerReadinessError(f"Live Guardian readiness field {key!r} is not {value!r}.")
    public_key, reported = readiness.get("signerPublicKey"), readiness.get("signerFingerprint")
    if not isinstance(public_key, str) or not public_key:
        raise SignerReadinessError("Live Guardian readiness does not expose its public signer key.")
    try: der = base64.b64decode(public_key, validate=True)
    except Exception as e: raise SignerReadinessError("Live Guardian signer public key is not valid base64 DER.") from e
    fingerprint = hashlib.sha256(der).hexdigest()
    if fingerprint != reported: raise SignerReadinessError("Live Guardian signer fingerprint metadata is inconsistent.")
    if fingerprint != expected_fingerprint:
        raise SignerReadinessError(f"Live Guardian signer fingerprint {fingerprint} does not match the pinned Android key.")
    proof = readiness.get("signerProof")
    if not isinstance(proof, dict): raise SignerReadinessError("Live Guardian readiness is missing its signer proof.")
    payload, signature = proof.get("payload"), proof.get("signature")
    if not isinstance(payload, str) or not isinstance(signature, str): raise SignerReadinessError("Live Guardian signer proof is malformed.")
    parts = payload.split("\n")
    if len(parts) != 3 or parts[0] != "guardian-license-signer-proof-v1" or not parts[1].startswith("issuedAt=") or not parts[2].startswith("nonce="):
        raise SignerReadinessError("Live Guardian signer proof payload format is invalid.")
    try: issued_at = int(parts[1].removeprefix("issuedAt="))
    except ValueError as e: raise SignerReadinessError("Live Guardian signer proof timestamp is invalid.") from e
    current = int(time.time()) if now is None else now
    if issued_at <= 0 or abs(current-issued_at)>300: raise SignerReadinessError("Live Guardian signer proof is stale.")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}", parts[2].removeprefix("nonce=")):
        raise SignerReadinessError("Live Guardian signer proof nonce is invalid.")
    try: sig = base64.b64decode(signature, validate=True)
    except Exception as e: raise SignerReadinessError("Live Guardian signer proof signature is not valid base64.") from e
    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="guardian-signer-", dir=output_dir) as td:
        d=pathlib.Path(td); (d/"pub.der").write_bytes(der); (d/"sig").write_bytes(sig); (d/"payload").write_text(payload,encoding="utf-8")
        subprocess.run(["openssl","pkey","-pubin","-inform","DER","-in",str(d/"pub.der"),"-out",str(d/"pub.pem")],check=True,capture_output=True)
        info=subprocess.run(["openssl","pkey","-pubin","-in",str(d/"pub.pem"),"-text","-noout"],check=True,capture_output=True,text=True).stdout
        m=re.search(r"Public-Key: \((\d+) bit\)",info)
        if not m or int(m.group(1))<2048: raise SignerReadinessError("Live Guardian signer public key is weaker than RSA-2048.")
        result=subprocess.run(["openssl","dgst","-sha256","-verify",str(d/"pub.pem"),"-signature",str(d/"sig"),str(d/"payload")],capture_output=True,text=True)
        if result.returncode: raise SignerReadinessError("Live Guardian RSA-SHA256 signer proof did not verify.")
    (output_dir/"guardian-license-live-signer-public-key.txt").write_text(public_key,encoding="ascii")
    (output_dir/"guardian-license-live-signer-fingerprint.txt").write_text(fingerprint,encoding="ascii")
    if github_env:
        with github_env.open("a",encoding="utf-8") as f: f.write(f"GUARDIAN_LICENSE_PUBLIC_KEY={public_key}\n")
    if github_output:
        with github_output.open("a",encoding="utf-8") as f: f.write("ready=true\n")
    return fingerprint

def main():
    p=argparse.ArgumentParser(); p.add_argument("--readiness-file",required=True,type=pathlib.Path); p.add_argument("--output-dir",type=pathlib.Path)
    p.add_argument("--github-env",type=pathlib.Path,default=os.environ.get("GITHUB_ENV")); p.add_argument("--github-output",type=pathlib.Path,default=os.environ.get("GITHUB_OUTPUT"))
    p.add_argument("--expected-fingerprint",default=EXPECTED_PUBLIC_KEY_SHA256); a=p.parse_args()
    try:
        readiness=json.loads(a.readiness_file.read_text(encoding="utf-8"))
        fp=verify_live_signer(readiness,a.expected_fingerprint,a.output_dir or a.readiness_file.parent,a.github_env,a.github_output)
    except (OSError,json.JSONDecodeError,SignerReadinessError,subprocess.CalledProcessError) as e:
        print(f"Guardian live signer verification failed: {e}",file=sys.stderr); return 1
    print(f"Verified live Guardian signer public key fingerprint: {fp}"); return 0
if __name__=="__main__": raise SystemExit(main())
