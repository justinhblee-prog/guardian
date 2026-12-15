from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/android-apk.yml"


class AndroidFinalVerificationReportTests(unittest.TestCase):
    def test_emulator_suite_runs_only_when_android_affecting_files_change(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        classifier = (ROOT / "scripts/android_vpn_runtime_scope.py").read_text(encoding="utf-8")
        self.assertIn("id: android_runtime_scope", source)
        self.assertIn("steps.android_runtime_scope.outputs.required == 'true'", source)
        self.assertIn("steps.android_runtime_scope.outputs.ui_required == 'true'", source)
        self.assertIn("ui_required=false", source)
        self.assertIn("android/", source)
        self.assertIn("server/license-api/", source)
        self.assertNotIn("server/filter-distribution/", classifier)
        self.assertIn("scripts/verify_android_emulator.sh", classifier)
        self.assertIn("VPN_RUNTIME_CLASS_PREFIXES", classifier)
        self.assertIn("Android VPN/DNS 실동작 검증 범위:", source)
        self.assertIn("Android UI 에뮬레이터 검증 범위:", source)

    def test_emulator_report_identifies_the_last_preflight_stage(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        script = (ROOT / "scripts/verify_android_emulator.sh").read_text(encoding="utf-8")
        self.assertIn("set_verification_stage network_preflight", script)
        self.assertIn("set_verification_stage apk_install", script)
        self.assertIn("set_verification_stage app_launch", script)
        self.assertIn("Last Android DNS probe:", script)
        self.assertIn(r"grep -Eq 'PING adguardteam\.github\.io \([^)]*\)'", script)
        self.assertIn("steps.android_emulator_install.outputs.stage", source)
        self.assertIn("마지막 수행 단계:", source)

    def test_final_report_reuses_the_verified_checksum_after_emulator_cleanup(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        section = source.split("- name: Write final runtime verification result", 1)[1]
        section = section.split("- name: Upload final verification report", 1)[0]
        self.assertIn('release/SHA256SUMS.txt', section)
        self.assertIn('id: apk_checksum', source)
        self.assertIn('steps.apk_checksum.outputs.apk_sha256', source)
        self.assertIn('APK_SHA256_FROM_BUILD', section)
        self.assertIn("app-debug[.]apk", section)
        self.assertIn('APK_STATUS="생성됨"', section)
        self.assertIn('APK_STATUS="빌드 단계 이전 실패 또는 APK 미생성"', section)
        self.assertIn('echo "Final APK status: $APK_STATUS"', section)
        self.assertIn('echo "Final APK SHA-256: $APK_SHA256"', section)
        self.assertIn('[[ "$APK_SHA256" =~ ^[0-9a-f]{64}$ ]]', section)


if __name__ == "__main__":
    unittest.main()
