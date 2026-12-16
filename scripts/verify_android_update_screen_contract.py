#!/usr/bin/env python3
"""Guard the update screen's automatic discovery and user-approved install contract."""
from pathlib import Path

source = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text()
start = source.index("private fun buildUpdates(")
end = source.index("private fun buildPrivateChannelAuthSection(", start)
screen = source[start:end]

required = {
    "automatic latest-version lookup starts on screen entry":
        "checkButton.post {\n            if (checkButton.isEnabled) checkButton.performClick()\n        }",
    "development channel lookup is wired": "DevUpdateManager.checkForUpdate(this@MainActivity",
    "public channel lookup is wired": "GuardianChannelUpdateManager.checkForUpdate(",
    "development APK download is wired": "val apk = DevUpdateManager.download(this@MainActivity, update)",
    "public APK download is wired": "val apk = GuardianStableUpdateManager.download(this@MainActivity, update)",
    "verified download enables explicit install": "setUpdateActionState(installButton, true)",
    "install is a separate user action": "installButton.setOnClickListener {",
    "install action is clearly labeled": 'text = "업데이트 설치"',
    "manual recheck is secondary": 'text = "다시 확인"',
}
missing = [label for label, snippet in required.items() if snippet not in screen]
if missing:
    raise SystemExit("Missing update-screen contract: " + "; ".join(missing))

auto_start = screen.split("// Discover the latest build on entry.", 1)[1]
if ".install(" in auto_start:
    raise SystemExit("Automatic discovery must never invoke installation.")

print("PASS: screen entry checks and downloads; only the explicit install button opens Android's installer.")
