from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"
VPN_E2E = ROOT / "scripts/verify_android_vpn_emulator.sh"


class AndroidPremiumScrollContractTests(unittest.TestCase):
    def test_premium_content_reserves_scroll_tail_for_the_last_card(self):
        source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        self.assertIn('dp(if (tab == "premium") 160 else 24)', source)
        self.assertIn("Premium contains a long feature list", source)

    def test_emulator_checks_the_last_feature_inside_the_scroll_viewport(self):
        source = VPN_E2E.read_text(encoding="utf-8")
        self.assertIn("premium_feature_card_visible()", source)
        self.assertIn("피싱 링크·APK 위험 신호 검사", source)
        self.assertIn("resolve_scroll_view_swipe", source)
        self.assertIn("for attempt in $(seq 1 24); do", source)
        self.assertIn("swipe_step=$((swipe_distance / 2))", source)


if __name__ == "__main__":
    unittest.main()
