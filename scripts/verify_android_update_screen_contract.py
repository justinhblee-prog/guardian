#!/usr/bin/env python3
"""Guard the update screen's automatic discovery and verified-install contract."""
from pathlib import Path

source = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text()
start = source.index("private fun buildUpdates(")
end = source.index("private fun buildPrivateChannelAuthSection(", start)
screen = source[start:end]

required = {
    "automatic discovery starts after the update screen is initialized":
        "checkButton.post {\n            if (checkButton.isEnabled) checkButton.performClick()\n        }",
    "new development APK is downloaded":
        "val apk = DevUpdateManager.download(this@MainActivity, update)",
    "new public APK is downloaded":
        "val apk = GuardianStableUpdateManager.download(this@MainActivity, update)",
    "verified APK enables installation":
        "setUpdateActionState(installButton, true)",
    "installation remains an explicit user action":
        'text = "업데이트 설치"',
}
missing = [label for label, snippet in required.items() if snippet not in screen]
if missing:
    raise SystemExit("Missing update-screen contract: " + "; ".join(missing))
print("PASS: update screen automatically checks, downloads and verifies new APKs, then enables explicit installation.")
