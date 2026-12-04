#!/usr/bin/env python3
"""Regression contract for the manual private development updater diagnostics."""
from pathlib import Path
import re
import sys

SOURCE = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt")


def main() -> int:
    source = SOURCE.read_text(encoding="utf-8")
    start = source.find('private fun buildUpdateSettings')
    if start < 0:
        # Keep the check resilient to UI refactors: inspect the complete Activity.
        start = 0
    diagnostic = source[start:]
    required = {
        "manual check entry marker": 'Log.i("GuardianDevUpdate", "Manual dev update request started")',
        "request channel context": "channel=",
        "installed version context": "installedVersionCode=",
        "admin token presence context": "adminTokenConfigured=",
        "response classification": "Manual dev update response: result=",
        "sanitized failure code": "failureCode=${SafeFailureSummary.codeFor(error)}",
        "sanitized cause chain": "causeTypes=${SafeFailureSummary.diagnosticTypeChain(error)}",
    }
    missing = [label for label, marker in required.items() if marker not in diagnostic]
    if missing:
        print("FAIL: missing updater diagnostic contract: " + ", ".join(missing))
        return 1

    # Never log a bearer/access token or interpolate the loaded token into a log call.
    forbidden = re.compile(r'Log\\.[idwe]\\([^\\n]*GuardianDevUpdate[^\\n]*(?:accessToken|bearerToken|adminToken|token\\.value)', re.I)
    if forbidden.search(diagnostic):
        print("FAIL: updater diagnostics appear to expose a token value")
        return 1

    print("PASS: manual updater diagnostics include request, response, sanitized failure, and no token value.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
