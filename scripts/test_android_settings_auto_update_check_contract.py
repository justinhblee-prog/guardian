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

    def test_opening_updates_screen_automatically_checks_selected_channel(self):
        self.assertIn("checkButton.post {", self.updater)
        self.assertIn("if (checkButton.isEnabled) checkButton.performClick()", self.updater)
        self.assertIn("DevUpdateManager.checkForUpdate(this@MainActivity", self.updater)
        self.assertIn("GuardianChannelUpdateManager.checkForUpdate(", self.updater)

    def test_new_dev_and_public_versions_are_downloaded_automatically(self):
        self.assertIn("val apk = DevUpdateManager.download(this@MainActivity, update)", self.updater)
        self.assertIn("val apk = GuardianStableUpdateManager.download(this@MainActivity, update)", self.updater)

    def test_install_button_is_enabled_only_after_verified_download(self):
        for manager in ("DevUpdateManager", "GuardianStableUpdateManager"):
            download = self.updater.index(f"val apk = {manager}.download(this@MainActivity, update)")
            enable = self.updater.index("setUpdateActionState(installButton, true)", download)
            self.assertGreater(enable, download)
        self.assertIn("업데이트 설치", self.updater)

    def test_install_requires_explicit_user_button_action(self):
        self.assertIn("installButton.setOnClickListener {", self.updater)
        self.assertIn("DevUpdateManager.install(this@MainActivity, apk)", self.updater)
        self.assertIn("GuardianStableUpdateManager.install(this@MainActivity, apk)", self.updater)
        auto_start = self.updater.split("// Discover the latest build on entry.", 1)[1]
        self.assertNotIn(".install(", auto_start)

    def test_changing_channel_invalidates_downloaded_apk_before_install(self):
        self.assertIn("if (developmentBuild || stableUpdaterEnabled)", self.updater)
        self.assertIn("updateSelectionGeneration++", self.updater)
        self.assertIn("downloaded = null", self.updater)
        self.assertIn("setUpdateActionState(installButton, false)", self.updater)
        self.assertIn('putString("guardian_update_channel_v1", selected)', self.updater)

    def test_ui_distinguishes_automatic_discovery_from_user_approved_install(self):
        self.assertIn("화면 진입 시 최신 업데이트를 자동 조회하고", self.updater)
        self.assertIn("새 APK는 자동 다운로드·검증합니다", self.updater)
        self.assertIn('text = "다시 확인"', self.updater)
        self.assertIn("Android 시스템 설치 확인 화면을 열었습니다.", self.updater)


if __name__ == "__main__":
    unittest.main()
