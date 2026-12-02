import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VPN_SCRIPT = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
MAIN_ACTIVITY = (
    ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"
).read_text(encoding="utf-8")
NAVIGATION = (
    ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianNavigation.kt"
).read_text(encoding="utf-8")


class AndroidExitNavigationTests(unittest.TestCase):
    def test_emulator_uses_the_real_settings_back_stack_for_exit_confirmation(self):
        update_message = 'echo "Settings > 일반 > 프로그램 업데이트 확인'
        start = VPN_SCRIPT.index(update_message)
        end = VPN_SCRIPT.index('exit_confirmation_xml=', start)
        navigation = VPN_SCRIPT[start:end]

        self.assertIn("for back_step in 1 2 3 4; do", navigation)
        self.assertEqual(navigation.count("adb_cmd shell input keyevent 4"), 1)
        self.assertNotIn('tap_content_description "설정"', navigation)
        self.assertNotIn('tap_content_description "종료 설정"', navigation)
        self.assertNotIn('scroll_to_text "종료"', navigation)

        # Back-stack ownership moved from MainActivity into GuardianNavigation.
        self.assertIn('"settings" -> "home"', NAVIGATION)
        self.assertIn('"settings-general", "settings-support", "settings-info", "rules", "premium" -> "settings"', NAVIGATION)
        self.assertIn('"updates" -> "settings-general"', NAVIGATION)
        self.assertIn("GuardianNavigation.backTarget(currentTab)?.let { target ->", MAIN_ACTIVITY)
        self.assertIn('.setTitle("Guardian 종료")', MAIN_ACTIVITY)
        self.assertIn('.setMessage("앱을 종료하시겠습니까?', MAIN_ACTIVITY)

    def test_exit_dialog_cancel_uses_the_stable_android_button_id(self):
        start = VPN_SCRIPT.index('exit_confirmation_xml=')
        end = VPN_SCRIPT.index('tap_content_description "설정"', start)
        dialog_check = VPN_SCRIPT[start:end]
        self.assertIn('node.attrib.get("resource-id")=="android:id/button2"', dialog_check)
        self.assertIn('node.attrib.get("text","").strip()=="취소"', dialog_check)


if __name__ == "__main__":
    unittest.main()
