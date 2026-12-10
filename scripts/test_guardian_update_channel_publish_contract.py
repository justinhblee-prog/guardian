from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/android-apk.yml"


class GuardianUpdateChannelPublishContractTests(unittest.TestCase):
    def test_dev_manifest_publishes_exactly_the_two_product_entitlements(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        section = source.split("- name: Publish development APK update release", 1)[1]
        section = section.split("\n      - name:", 1)[0]
        self.assertIn("for TRACK in FREE PAID; do", section)
        self.assertIn('"track": track', section)
        self.assertIn('"channel": "dev"', section)
        self.assertIn("FREE and PAID update manifests are independently published and verified.", section)
        self.assertNotIn("FREE, LICENSE and PREMIUM", section)
        self.assertNotIn("for TRACK in FREE LICENSE PREMIUM; do", section)

    def test_each_track_is_read_back_and_apk_hash_is_verified(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        section = source.split("- name: Publish development APK update release", 1)[1]
        section = section.split("\n      - name:", 1)[0]
        self.assertIn('/v1/updates/dev?track=$TRACK', section)
        self.assertIn("private storage round-trip verified", section)
        self.assertIn("hashlib.sha256(downloaded).digest() == hashlib.sha256(source).digest()", section)


if __name__ == "__main__":
    unittest.main()
