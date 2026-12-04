#!/usr/bin/env python3
"""Regression contract for the manual private development updater diagnostics."""
from pathlib import Path
import re
import sys

SOURCE = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt")


def main() -> int:
    source = SOURCE.read_text(encoding="utf-8")
    required = {
        "manual check entry marker": 'Log.i("GuardianDevUpdate", "Manual dev update request started")',
        "request channel context": 'channel=${if (developmentBuild) "dev" else "stable"}',
        "installed version context": "installedVersionCode=${BuildConfig.VERSION_CODE}",
        "admin token presence context": "adminTokenStored=${AdminChannelAuthClient.hasStoredToken(this@MainActivity)}",
        "response classification": "Manual dev update response: result=",
        "sanitized failure code": "failureCode=${SafeFailureSummary.codeFor(error)}",
        "sanitized cause chain": "causeTypes=${SafeFailureSummary.diagnosticTypeChain(error)}",
    }
    missing = [label for label, marker in required.items() if marker not in source]
    if missing:
        print("FAIL: missing updater diagnostic contract: " + ", ".join(missing))
        return 1

    # Never log a bearer/access token or interpolate the loaded token into a log call.
    forbidden = re.compile(r'Log\.[idwe]\([^\n]*GuardianDevUpdate[^\n]*(?:accessToken|bearerToken|adminToken|token\.value)', re.I)
    if forbidden.search(source):
        print("FAIL: updater diagnostics appear to expose a token value")
        return 1

    print("PASS: manual updater diagnostics include request, response, sanitized failure, and no token value.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
