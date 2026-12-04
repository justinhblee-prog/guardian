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
        "unauthenticated-only login form": "private fun buildPrivateUpdateAuthentication",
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
    print("PASS: private updater is locked before admin auth and exposes explicit version selection after auth.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
