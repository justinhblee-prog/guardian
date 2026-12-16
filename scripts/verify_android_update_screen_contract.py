#!/usr/bin/env python3
"""Guard the update screen's manual lookup and user-approved install contract."""
from pathlib import Path

source = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text()
policy = Path("android/app/src/main/java/com/guardian/adblock/GuardianUpdateScreenPolicy.kt").read_text()
start = source.index("private fun buildUpdates(")
end = source.index("private fun buildPrivateChannelAuthSection(", start)
screen = source[start:end]

for forbidden in (
    "checkButton.post",
    "checkButton.performClick()",
    "postSettingsUpdateCheck(",
    "loadTrackVersions(",
    "최신 버전 자동 조회 중",
):
    if forbidden in screen:
        raise SystemExit(f"Update screen must not auto-query or show a stuck lookup label: found {forbidden!r}")

required = {
    "check button is clearly labeled": 'text = "업데이트 확인"',
    "development channel lookup is wired": "DevUpdateManager.checkForUpdate(this@MainActivity",
    "public channel lookup is wired": "GuardianChannelUpdateManager.checkForUpdate(",
    "development APK download is wired": "val apk = DevUpdateManager.download(this@MainActivity, update)",
    "public APK download is wired": "val apk = GuardianStableUpdateManager.download(this@MainActivity, update)",
    "verified download enables explicit install": "setUpdateActionState(installButton, true)",
    "install is a separate user action": "installButton.setOnClickListener {",
    "install action is clearly labeled": 'text = "업데이트 설치"',
    "locally cached verified APK is discovered": "GuardianUpdateScreenPolicy.findLatestCachedApk(",
    "cached APK surfaces its actual version": "GuardianUpdateScreenPolicy.versionItem(",
    "idle selector label is not a permanent lookup": "GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL",
    "up-to-date result updates the selector": "GuardianUpdateScreenPolicy.upToDateSelectorLabel(",
    "failed lookup updates the selector": "GuardianUpdateScreenPolicy.CHECK_FAILED_SELECTOR_LABEL",
    "completed download updates the selector and status": "GuardianUpdateScreenPolicy.downloadedFeedback(",
    "screen explains lookup is manual": "업데이트 확인’ 버튼을 눌렀을 때만 실행됩니다",
}
missing = [label for label, snippet in required.items() if snippet not in screen]
if missing:
    raise SystemExit("Missing update-screen contract: " + "; ".join(missing))

if ".install(" in screen.split("installButton.setOnClickListener {", 1)[0]:
    raise SystemExit("Update discovery must never invoke installation.")

if "최신 버전 자동 조회 중" in source or "최신 버전 자동 조회 중" in policy:
    raise SystemExit("The stuck automatic lookup label must not remain anywhere in the update UI.")

policy_required = (
    'const val CHECK_BUTTON_LABEL = "업데이트 확인"',
    "업데이트 확인 버튼을 눌러",
    "업데이트 확인을 눌러 버전을 조회하세요",
    "현재 최신 버전",
    "버전 조회 실패",
    "다운로드 완료",
)
missing_policy = [snippet for snippet in policy_required if snippet not in policy]
if missing_policy:
    raise SystemExit("Missing update-screen policy contract: " + "; ".join(missing_policy))

print("PASS: update lookup is user-initiated; cached/downloaded/failed states refresh the selector; only the explicit install button opens Android's installer.")
