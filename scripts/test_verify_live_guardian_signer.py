import base64, hashlib, pathlib, secrets, subprocess, tempfile, time, unittest
from scripts.verify_live_guardian_signer import SignerReadinessError, verify_live_signer

class VerifyLiveGuardianSignerTests(unittest.TestCase):
    def readiness(self, root):
        key=root/"private.pem"; payload_file=root/"payload"; sig=root/"sig"
        subprocess.run(["openssl","genpkey","-algorithm","RSA","-pkeyopt","rsa_keygen_bits:2048","-out",str(key)],check=True,capture_output=True)
        der=subprocess.run(["openssl","pkey","-in",str(key),"-pubout","-outform","DER"],check=True,capture_output=True).stdout
        nonce=base64.urlsafe_b64encode(secrets.token_bytes(32)).decode().rstrip("=")
        payload=f"guardian-license-signer-proof-v1\nissuedAt={int(time.time())}\nnonce={nonce}"
        payload_file.write_text(payload)
        subprocess.run(["openssl","dgst","-sha256","-sign",str(key),"-out",str(sig),str(payload_file)],check=True,capture_output=True)
        fp=hashlib.sha256(der).hexdigest()
        return {"ok":True,"service":"guardian-license-api","database":"ready","signer":"ready","signerPublicKey":base64.b64encode(der).decode(),"signerFingerprint":fp,"signerProof":{"payload":payload,"signature":base64.b64encode(sig.read_bytes()).decode()}},fp
    def test_valid_proof_exports_only_public_key(self):
        with tempfile.TemporaryDirectory() as td:
            root=pathlib.Path(td); ready,fp=self.readiness(root); env=root/"env"; out=root/"out"
            self.assertEqual(verify_live_signer(ready,fp,out,env),fp)
            self.assertIn("GUARDIAN_LICENSE_PUBLIC_KEY=",env.read_text())
            self.assertTrue((out/"guardian-license-live-signer-public-key.txt").exists())
            self.assertFalse((out/"private.pem").exists())
    def test_rejects_pinned_fingerprint_mismatch(self):
        with tempfile.TemporaryDirectory() as td:
            root=pathlib.Path(td); ready,_=self.readiness(root)
            with self.assertRaisesRegex(SignerReadinessError,"does not match the pinned"): verify_live_signer(ready,"0"*64,root/"out")
    def test_rejects_invalid_base64(self):
        with tempfile.TemporaryDirectory() as td:
            root=pathlib.Path(td); ready,fp=self.readiness(root); ready["signerPublicKey"]="bad!!"
            with self.assertRaisesRegex(SignerReadinessError,"not valid base64 DER"): verify_live_signer(ready,fp,root/"out")
    def test_rejects_stale_proof(self):
        with tempfile.TemporaryDirectory() as td:
            root=pathlib.Path(td); ready,fp=self.readiness(root); parts=ready["signerProof"]["payload"].split("\n"); parts[1]=f"issuedAt={int(time.time())-600}"; ready["signerProof"]["payload"]="\n".join(parts)
            with self.assertRaisesRegex(SignerReadinessError,"stale"): verify_live_signer(ready,fp,root/"out")
if __name__=="__main__": unittest.main()
