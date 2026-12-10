from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/android-production-release.yml"


class StableManifestPublishContractTests(unittest.TestCase):
    def test_production_release_publishes_both_stable_entitlement_manifests(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        release = source.split("  production-release:", 1)[1]
        self.assertIn("id-token: write", release)
        self.assertIn("Publish signed STABLE manifests for FREE and PAID", release)
        self.assertIn("for TRACK in FREE PAID; do", release)
        self.assertIn('"channel": "stable"', release)
        self.assertIn('"publicToUsers": False', release)
        self.assertIn("/v1/admin/updates/upload-url", release)
        self.assertIn("/v1/admin/updates/publish", release)
        self.assertIn("/v1/updates/stable?track=$TRACK", release)
        self.assertIn("STABLE manifest and APK round-trip verified", release)

    def test_stable_publish_uses_github_oidc_and_checks_exact_apk_hash(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        release = source.split("  production-release:", 1)[1]
        self.assertIn("audience=guardian-update-publish", release)
        self.assertIn("GUARDIAN_UPDATE_OIDC_TOKEN", release)
        self.assertIn("hashlib.sha256(copy).digest() == hashlib.sha256(original).digest()", release)
        self.assertIn("Neon STABLE FREE and PAID manifests: published and read-back verified", release)


if __name__ == "__main__":
    unittest.main()
