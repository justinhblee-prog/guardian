import base64
import hashlib
import pathlib
import secrets
import subprocess
import tempfile
import time
import unittest

from scripts.verify_live_guardian_signer import SignerReadinessError, verify_live_signer


class VerifyLiveGuardianSignerTests(unittest.TestCase):
    def _signed_readiness(self, directory: pathlib.Path):
        private_key = directory / "private.pem"
        payload_path = directory / "payload.txt"
        signature_path = directory / "signature.bin"
        subprocess.run(
            ["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", str(private_key)],
            check=True,
            capture_output=True,
        )
        public_der = subprocess.run(
            ["openssl", "pkey", "-in", str(private_key), "-pubout", "-outform", "DER"],
            check=True,
            capture_output=True,
        ).stdout
        issued_at = int(time.time())
        nonce = base64.urlsafe_b64encode(secrets.token_bytes(32)).decode("ascii").rstrip("=")
        payload = f"guardian-license-signer-proof-v1\nissuedAt={issued_at}\nnonce={nonce}"
        payload_path.write_text(payload, encoding="utf-8")
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", str(private_key), "-out", str(signature_path), str(payload_path)],
            check=True,
            capture_output=True,
        )
        public_key = base64.b64encode(public_der).decode("ascii")
        fingerprint = hashlib.sha256(public_der).hexdigest()
        readiness = {
            "ok": True,
            "service": "guardian-license-api",
            "database": "ready",
            "signer": "ready",
            "signerPublicKey": public_key,
            "signerFingerprint": fingerprint,
            "signerProof": {
                "payload": payload,
                "signature": base64.b64encode(signature_path.read_bytes()).decode("ascii"),
            },
        }
        return readiness, public_key, fingerprint

    def test_valid_live_signer_exports_only_public_key_and_readiness(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, public_key, fingerprint = self._signed_readiness(root)
            github_env = root / "github-env"
            github_output = root / "github-output"
            actual = verify_live_signer(readiness, fingerprint, root / "out", github_env, github_output)
            self.assertEqual(actual, fingerprint)
            self.assertEqual(github_env.read_text(encoding="utf-8"), f"GUARDIAN_LICENSE_PUBLIC_KEY={public_key}\n")
            self.assertEqual(github_output.read_text(encoding="utf-8"), "ready=true\n")
            self.assertEqual(
                (root / "out/guardian-license-live-signer-public-key.txt").read_text(encoding="ascii"),
                public_key,
            )
            self.assertEqual(
                (root / "out/guardian-license-live-signer-fingerprint.txt").read_text(encoding="ascii"),
                fingerprint,
            )
            self.assertFalse((root / "out/private.pem").exists())

    def test_rejects_public_key_fingerprint_mismatch(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, _, fingerprint = self._signed_readiness(root)
            with self.assertRaisesRegex(SignerReadinessError, "does not match the pinned Android key"):
                verify_live_signer(readiness, "0" * 64, root / "out")

    def test_rejects_malformed_signer_proof_nonce(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, _, fingerprint = self._signed_readiness(root)
            readiness["signerProof"]["payload"] = readiness["signerProof"]["payload"].replace(
                readiness["signerProof"]["payload"].split("\\n")[2],
                "nonce=short",
            )
            with self.assertRaisesRegex(SignerReadinessError, "nonce is invalid"):
                verify_live_signer(readiness, fingerprint, root / "out")

    def test_rejects_stale_signer_proof(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, _, fingerprint = self._signed_readiness(root)
            parts = readiness["signerProof"]["payload"].split("\n")
            parts[1] = f"issuedAt={int(time.time()) - 600}"
            readiness["signerProof"]["payload"] = "\n".join(parts)
            with self.assertRaisesRegex(SignerReadinessError, "is stale"):
                verify_live_signer(readiness, fingerprint, root / "out")

    def test_rejects_tampered_signer_proof_signature(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, _, fingerprint = self._signed_readiness(root)
            signature = bytearray(base64.b64decode(readiness["signerProof"]["signature"]))
            signature[0] ^= 1
            readiness["signerProof"]["signature"] = base64.b64encode(signature).decode("ascii")
            with self.assertRaisesRegex(SignerReadinessError, "proof did not verify"):
                verify_live_signer(readiness, fingerprint, root / "out")

    def test_rejects_invalid_public_key_base64(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            readiness, _, fingerprint = self._signed_readiness(root)
            readiness["signerPublicKey"] = "not-base64!"
            with self.assertRaisesRegex(SignerReadinessError, "not valid base64 DER"):
                verify_live_signer(readiness, fingerprint, root / "out")


if __name__ == "__main__":
    unittest.main()
