#!/usr/bin/env python3
"""Regression contract for authenticated private updater UI and version selection."""
from pathlib import Path
import sys

SOURCE = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt")
MANAGER = Path("android/app/src/main/java/com/guardian/adblock/DevUpdateManager.kt")
SESSION_STORE = Path("android/app/src/main/java/com/guardian/adblock/GuardianAdminSessionStore.kt")
FILTER_MANAGER = Path("android/app/src/main/java/com/guardian/adblock/FilterListManager.kt")


def main() -> int:
    ui = SOURCE.read_text(encoding="utf-8")
    manager = MANAGER.read_text(encoding="utf-8")
    session_store = SESSION_STORE.read_text(encoding="utf-8")
    filter_manager = FILTER_MANAGER.read_text(encoding="utf-8")
    checks = {
        "unauthenticated updater gate": "if (developmentBuild && !adminSessionAvailable)",
        "unauthenticated-only login form": ("private fun buildPrivateChannelAuthSection" if "private fun buildPrivateChannelAuthSection" in ui else "private fun buildPrivateUpdateAuthentication"),
        "version selector": 'text("설치 버전 선택"',
        "version-specific update request": "DevUpdateManager.checkForUpdate(this@MainActivity, selectedVersionCode)",
        "logout clears credentials": "AdminChannelAuthClient.clear(this@MainActivity)",
        "logout rebuilds locked settings": 'showTab("settings")',
        "authenticated versions endpoint": '"/v1/admin/updates"',
        "selected version query": '?versionCode=$it',
        "no automatic download or install on resume/login": "runAutomaticDevUpdateCheck" not in ui,
        "manual install requires explicit install action": "installButton.setOnClickListener" in ui,
        "version selector uses a high-contrast custom adapter": "versionSelector.adapter = object : ArrayAdapter<Any>" in ui and "setTextColor(Color.WHITE)" in ui,
        "disabled updater buttons retain readable contrast": "Color.rgb(190, 201, 216)" in ui and "setStroke(dp(1), Color.rgb(79, 96, 116))" in ui,
        "disabled updater buttons avoid excessive dimming": "else 0.88f" in ui,
        "empty version list does not disable manual update check": "setUpdateActionState(checkButton, true)" in ui and "선택 가능한 새 버전 없음" in ui,
        "manual latest-release check works without selected version": "선택 가능한 버전이 없어 최신 개발 릴리스를 직접 확인합니다" in ui and "if (developmentBuild && selectedVersionCode == null)" not in ui,
        "version-list API failure keeps manual check available": "버전 목록 조회 실패" in ui and "setUpdateActionState(checkButton, true)" in ui,
        "general updater chevron is compact": "LinearLayout.LayoutParams(dp(24), dp(24))" in ui and "textSize = 14f" in ui,
    }
    missing = [label for label, marker in checks.items() if (not marker if isinstance(marker, bool) else marker not in ui + manager)]
    if missing:
        print("FAIL: missing admin updater UI contract: " + ", ".join(missing))
        return 1
    gate = ui.index("if (developmentBuild && !adminSessionAvailable)")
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
        on_resume_start = ui.index("override fun onResume")
        on_resume_end = ui.find("\n    override fun ", on_resume_start + 1)
        on_resume = ui[on_resume_start:on_resume_end if on_resume_end >= 0 else on_resume_start + 1200]
        updates_start = ui.index("private fun buildUpdates(body: LinearLayout)")
        updates_end = ui.find("\n    private fun ", updates_start + 1)
        updates = ui[updates_start:updates_end if updates_end >= 0 else len(ui)]
        admin_start = ui.index("private fun buildAdmin(body: LinearLayout)")
        admin_end = ui.find("\n    private fun ", admin_start + 1)
        admin = ui[admin_start:admin_end if admin_end >= 0 else len(ui)]
        info_start = ui.index("private fun buildSettingsInfo")
        info_end = ui.find("\n    private fun ", info_start + 1)
        info = ui[info_start:info_end if info_end >= 0 else len(ui)]
        settings_start = ui.index("private fun buildSettings(body: LinearLayout)")
        settings_end = ui.find("\n    private fun ", settings_start + 1)
        settings = ui[settings_start:settings_end if settings_end >= 0 else len(ui)]
        auth_logout_start = ui.index("adminLogoutButton = Button(this).apply")
        auth_logout_end = ui.index("privateChannelAuth.addView(adminLogoutButton", auth_logout_start)
        auth_logout = ui[auth_logout_start:auth_logout_end]
        ui_checks = {
            "admin sign-out rebuilds the locked updater state": 'showTab("settings")' in auth_logout,
            "auth is preserved on app resume": "AdminChannelAuthClient.clear(" not in on_resume,
            "auth is preserved by updater actions": "AdminChannelAuthClient.clear(" not in updates,
            "encrypted admin session is not deleted on read failure": "remove(key)" not in session_store and 'GuardianAdminSessionStorageException("keystore_decryption"' in session_store,
            "session decryption never creates a replacement key": "existingSecretKey()" in session_store,
            "admin auth errors use operation-specific messaging": 'SafeFailureSummary.describeForOperation(error, "관리자 로그인 처리 중 예기치 않은 오류가 발생했습니다")' in ui,
            "dev update errors use operation-specific messaging": 'SafeFailureSummary.describeForOperation(error, "개발 업데이트 처리 중 예기치 않은 오류가 발생했습니다")' in ui,
            "PRO activation is not in General": "PRO 라이선스 활성화" not in general,
            "PRO activation is inside Premium": "buildLicenseActivationSection(body)" in premium,
            "operating server is collapsed": 'settingsAccordion("운영 서버 주소"' in general,
            "filter server is collapsed": 'settingsAccordion("서명 필터 배포 서버"' in general,
            "DNS settings are collapsed": 'settingsAccordion("DNS 업스트림 서버 · 암호화 연결"' in general,
            "app VPN pause is collapsed": 'settingsAccordion("앱 실행 중 VPN 자동 일시중지"' in ui,
            "private updater auth is debug-only": "if (BuildConfig.DEBUG) {\n            body.addView(buildPrivateChannelAuthSection()" in general,
            "admin workspace has its own OTP login in all build variants": 'buildPrivateChannelAuthSection(\n                sectionTitle = "관리자 인증",\n                isPrivateUpdater = false' in admin,
            "mobile settings rail is icon-only": "val compactRail = resources.configuration.screenWidthDp < 600" in ui and "if (!compactRail)" in ui and "LinearLayout.LayoutParams(dp(if (compactRail) 58 else 104), -1)" in ui,
            "phone bottom navigation is larger": "LinearLayout.LayoutParams(0, dp(56), 1f)" in ui,
            "filter source deletion has a separate settings menu": 'Triple("filter-sources", "⌫", "보호 및 필터 소스 삭제")' in settings and '"filter-sources" -> buildFilterSourceMaintenance(content)' in settings,
            "app exit is a separate settings menu": 'Triple("exit", "⏻", "앱 종료")' in settings and '"exit" -> buildExitSettings(content)' in settings,
            "filter cleanup preserves anti-rollback history": "manifest_timestamps.properties is deliberately preserved" in filter_manager,
            "private update description is manual": "실행 시 비공개 개발 채널을 자동 확인" not in ui,
            "annual license UI shows signed underlying expiry, not 24-hour refresh expiry": "Date(entitlement.licenseExpiresAt * 1000L)" in ui,
            "legacy entitlement refreshes in background to retrieve actual expiry": "entitlement.licenseExpiresAt == entitlement.expiresAt" in ui and "LicenseApiClient.refresh(applicationContext)" in ui,
            "admin license duration spinner uses high-contrast text": "object : ArrayAdapter<String>" in admin and "setTextColor(white)" in admin,
            "information page links to Guardian GitHub repository": "https://github.com/justinhblee-prog/guardian" in info and "Guardian GitHub 프로젝트 열기" in info,
            "PRO preview separates license entitlement from feature validation state": "PRO 라이선스 권한 확인됨 · 아래 문구는 기능별 구현 및 실기기 검증 현황" in ui,
        }
        failed_ui = [name for name, passed in ui_checks.items() if not passed]
        if failed_ui:
            print("FAIL: Guardian 1.0 settings UI contract: " + ", ".join(failed_ui))
            return 1
    print("PASS: private updater is locked before admin auth, explicit version selection is required, and 1.0 settings are grouped.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
