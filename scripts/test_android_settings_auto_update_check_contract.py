from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"
UPDATE_POLICY = ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianUpdateScreenPolicy.kt"


class AndroidSettingsManualUpdateCheckContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        cls.policy = UPDATE_POLICY.read_text(encoding="utf-8")
        cls.updater = cls.source.split("private fun buildUpdates(body: LinearLayout)", 1)[1].split(
            "private fun buildPrivateChannelAuthSection", 1
        )[0]

    def test_opening_updates_screen_does_not_query_the_server(self):
        self.assertNotIn("checkButton.post", self.updater)
        self.assertNotIn("checkButton.performClick()", self.updater)
        self.assertNotIn("postSettingsUpdateCheck", self.source)
        self.assertNotIn("loadTrackVersions", self.updater)
        self.assertIn("업데이트 확인’ 버튼을 눌렀을 때만 실행됩니다", self.updater)

    def test_manual_update_check_button_runs_lookup_and_download(self):
        self.assertIn('text = "업데이트 확인"', self.updater)
        self.assertIn("DevUpdateManager.checkForUpdate(this@MainActivity", self.updater)
        self.assertIn("GuardianChannelUpdateManager.checkForUpdate(", self.updater)
        self.assertIn("val apk = DevUpdateManager.download(this@MainActivity, update)", self.updater)
        self.assertIn("val apk = GuardianStableUpdateManager.download(this@MainActivity, update)", self.updater)

    def test_install_button_is_enabled_only_after_verified_download(self):
        for manager in ("DevUpdateManager", "GuardianStableUpdateManager"):
            download = self.updater.index(f"val apk = {manager}.download(this@MainActivity, update)")
            enable = self.updater.index("setUpdateActionState(installButton, true)", download)
            self.assertGreater(enable, download)
        self.assertIn("업데이트 설치", self.updater)
        self.assertIn("GuardianUpdateScreenPolicy.findLatestCachedApk(", self.updater)
        self.assertIn("if (initialCachedUpdate != null) setUpdateActionState(installButton, true)", self.updater)

    def test_install_requires_explicit_user_button_action(self):
        self.assertIn("installButton.setOnClickListener {", self.updater)
        self.assertIn("DevUpdateManager.install(this@MainActivity, apk)", self.updater)
        self.assertIn("GuardianStableUpdateManager.install(this@MainActivity, apk)", self.updater)
        before_install = self.updater.split("installButton.setOnClickListener {", 1)[0]
        self.assertNotIn(".install(", before_install)

    def test_selector_is_never_stuck_on_an_automatic_lookup_label(self):
        self.assertNotIn("최신 버전 자동 조회 중", self.source)
        self.assertNotIn("최신 버전 자동 조회 중", self.policy)
        self.assertIn("GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL", self.updater)
        self.assertIn("GuardianUpdateScreenPolicy.versionItem(", self.updater)
        self.assertIn("GuardianUpdateScreenPolicy.upToDateSelectorLabel(", self.updater)
        self.assertIn("GuardianUpdateScreenPolicy.CHECK_FAILED_SELECTOR_LABEL", self.updater)
        self.assertIn("GuardianUpdateScreenPolicy.downloadedFeedback(", self.updater)

    def test_changing_channel_invalidates_downloaded_apk_before_install(self):
        self.assertIn("if (developmentBuild || stableUpdaterEnabled)", self.updater)
        self.assertIn("updateSelectionGeneration++", self.updater)
        self.assertIn("downloaded = null", self.updater)
        self.assertIn("downloadedVersionCode = null", self.updater)
        self.assertIn("setUpdateActionState(installButton, false)", self.updater)
        self.assertIn('putString("guardian_update_channel_v1", selected)', self.updater)

    def test_policy_labels_describe_manual_check_and_ready_states(self):
        self.assertIn('const val CHECK_BUTTON_LABEL = "업데이트 확인"', self.policy)
        self.assertIn("업데이트 확인 버튼을 눌러", self.policy)
        self.assertIn('const val IDLE_SELECTOR_LABEL = "업데이트 확인을 눌러 버전을 조회하세요"', self.policy)
        self.assertIn("현재 최신 버전", self.policy)
        self.assertIn("버전 조회 실패", self.policy)
        self.assertIn("다운로드 완료", self.policy)
        self.assertIn("Android 시스템 설치 확인 화면을 열었습니다.", self.updater)


if __name__ == "__main__":
    unittest.main()
