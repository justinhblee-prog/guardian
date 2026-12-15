from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


class AndroidSettingsAutoUpdateCheckContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        cls.updater = cls.source.split("private fun buildUpdates(body: LinearLayout)", 1)[1].split(
            "private fun buildPrivateChannelAuthSection", 1
        )[0]
        cls.policy_helper = cls.source.split("private fun postSettingsUpdateCheck(", 1)[1].split(
            "private fun setUpdateActionButtons", 1
        )[0]

    def test_development_channel_uses_six_hour_auto_check_after_version_list_load(self):
        self.assertIn("GuardianAutoUpdateCheckPolicy.DEVELOPMENT_INTERVAL_MILLIS", self.updater)
        self.assertIn("postSettingsUpdateCheck(selectedChannelForAutoCheck, autoCheckInterval, checkButton, feedback)", self.updater)

    def test_customer_channels_use_twenty_four_hour_auto_check(self):
        self.assertIn("GuardianAutoUpdateCheckPolicy.STABLE_INTERVAL_MILLIS", self.updater)
        self.assertIn("postSettingsUpdateCheck(", self.updater)
        self.assertIn("initialChannel,", self.updater)

    def test_successful_dev_and_customer_checks_record_channel_throttle(self):
        self.assertIn('recordSettingsUpdateCheck("dev")', self.updater)
        self.assertIn("recordSettingsUpdateCheck(selectedChannel.lowercase())", self.updater)

    def test_auto_check_is_throttled_and_reuses_the_visible_check_action(self):
        self.assertIn("shouldRunAutomaticSettingsUpdateCheck(channel, intervalMillis)", self.policy_helper)
        self.assertIn("checkButton.performClick()", self.policy_helper)

    def test_auto_check_does_not_install_and_user_install_action_remains_separate(self):
        self.assertNotIn(".install(", self.policy_helper)
        self.assertIn("DevUpdateManager.install(this@MainActivity, apk)", self.updater)
        self.assertIn("GuardianStableUpdateManager.install(this@MainActivity, apk)", self.updater)
        self.assertIn("업데이트 설치", self.updater)

    def test_ui_explains_auto_download_but_manual_install_approval(self):
        self.assertIn("자동 확인: 개발판 6시간 간격, BETA·STABLE 24시간 간격", self.updater)
        self.assertIn("Android 시스템 설치 확인 화면을 열었습니다.", self.updater)


if __name__ == "__main__":
    unittest.main()
