#!/usr/bin/env python3
"""Classify whether changed files require the full Android VPN/DNS emulator suite."""

from __future__ import annotations

import sys


VPN_RUNTIME_PREFIXES = (
    "shared/",
    "server/filter-distribution/",
    "android/app/src/main/assets/",
    "android/app/src/main/jniLibs/",
    "android/app/src/main/cpp/",
)

VPN_RUNTIME_EXACT = {
    "android/app/src/main/AndroidManifest.xml",
    "android/build.gradle",
    "android/settings.gradle",
    "android/gradle.properties",
    "android/gradlew",
    "build.gradle",
    "settings.gradle",
    "gradle.properties",
    "gradlew",
    "gradle/wrapper/gradle-wrapper.properties",
    "scripts/verify_android_emulator.sh",
    "scripts/extract_dns_probe_domain.py",
}

VPN_RUNTIME_CLASS_PREFIXES = (
    "GuardianVpn",
    "Vpn",
    "Dns",
    "Filter",
    "ProtectionRestore",
    "ProtectionForegroundRestoreRetryPolicy",
    "ForegroundAppMonitor",
    "AppForegroundPauseSettings",
    "InstalledAppInventory",
)


def requires_full_vpn_runtime(paths: list[str]) -> bool:
    for path in paths:
        # Distribution tests validate publisher contracts but do not change the
        # Android VPN/DNS runtime or bundled filter inputs.
        if path.startswith("server/filter-distribution/test/"):
            continue
        if path in VPN_RUNTIME_EXACT or path.startswith(VPN_RUNTIME_PREFIXES):
            return True
        if path.startswith("android/app/src/main/java/com/guardian/adblock/"):
            filename = path.rsplit("/", 1)[-1]
            if filename.endswith(".kt") and filename.startswith(VPN_RUNTIME_CLASS_PREFIXES):
                return True
    return False


def main() -> int:
    paths = [line.strip() for line in sys.stdin if line.strip()]
    print("required" if requires_full_vpn_runtime(paths) else "not_required")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
