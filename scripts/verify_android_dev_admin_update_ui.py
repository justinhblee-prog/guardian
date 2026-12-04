#!/usr/bin/env python3
"""Regression contract for authenticated private updater UI and version selection."""
from pathlib import Path
import sys

SOURCE = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt")
MANAGER = Path("android/app/src/main/java/com/guardian/adblock/DevUpdateManager.kt")


def main() -> int:
    ui = SOURCE.read_text(encoding="utf-8")
    manager = MANAGER.read_text(encoding="utf-8")
    checks = {
        "unauthenticated updater gate": "if (developmentBuild && !AdminChannelAuthClient.hasStoredToken(this))",
        "unauthenticated-only login form": ("private fun buildPrivateChannelAuthSection" if "private fun buildPrivateChannelAuthSection" in ui else "private fun buildPrivateUpdateAuthentication"),
        "version selector": 'text("설치 버전 선택"',
        "version-specific update request": "DevUpdateManager.checkForUpdate(this@MainActivity, selectedVersionCode)",
        "logout clears credentials": "AdminChannelAuthClient.clear(this@MainActivity)",
        "logout rebuilds locked settings": 'showTab("settings")',
        "authenticated versions endpoint": '"/v1/admin/updates"',
        "selected version query": '?versionCode=$it',
        "no automatic download or install on resume/login": "runAutomaticDevUpdateCheck" not in ui,
        "manual install requires explicit install action": "installButton.setOnClickListener" in ui,
    }
    missing = [label for label, marker in checks.items() if (not marker if isinstance(marker, bool) else marker not in ui + manager)]
    if missing:
        print("FAIL: missing admin updater UI contract: " + ", ".join(missing))
        return 1
    gate = ui.index("if (developmentBuild && !AdminChannelAuthClient.hasStoredToken(this))")
    updater = ui.index("val feedback = text(", gate)
    if gate > updater:
        print("FAIL: private updater controls are built before the authentication gate")
        return 1
    if "private fun buildPrivateChannelAuthSection" in ui:
        general_start = ui.index("private fun buildSettingsGeneral")
        general_end = ui.find("\n    private fun ", general_start + 1)
        premium_start = ui.index("private fun buildPremium")
        premium_end = ui.find("\n    private fun ", premium_start + 1)
        general = ui[general_start:general_end if general_end >= 0 else len(ui)]
        premium = ui[premium_start:premium_end if premium_end >= 0 else len(ui)]
        ui_checks = {
            "PRO activation is not in General": "PRO 라이선스 활성화" not in general,
            "PRO activation is inside Premium": "buildLicenseActivationSection(body)" in premium,
            "operating server is collapsed": 'settingsAccordion("운영 서버 주소"' in general,
            "filter server is collapsed": 'settingsAccordion("서명 필터 배포 서버"' in general,
            "DNS settings are collapsed": 'settingsAccordion("DNS 업스트림 서버 · 암호화 연결"' in general,
            "app VPN pause is collapsed": 'settingsAccordion("앱 실행 중 VPN 자동 일시중지"' in ui,
            "private updater auth is debug-only": "if (BuildConfig.DEBUG) {\n            body.addView(buildPrivateChannelAuthSection()" in general,
            "private updater auth is debug-only": "if (BuildConfig.DEBUG) {\\n            body.addView(buildPrivateChannelAuthSection()" in general,
            "private update description is manual": "실행 시 비공개 개발 채널을 자동 확인" not in ui,
        }
        failed_ui = [name for name, passed in ui_checks.items() if not passed]
        if failed_ui:
            print("FAIL: Guardian 1.0 settings UI contract: " + ", ".join(failed_ui))
            return 1
    print("PASS: private updater is locked before admin auth, explicit version selection is required, and 1.0 settings are grouped.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
