#!/usr/bin/env python3
"""Classify whether changed files require the full Android VPN/DNS emulator suite."""

from __future__ import annotations

import sys


VPN_RUNTIME_PREFIXES = (
    "shared/",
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

# Keep the emulator gate tied to files that can change the actual DNS query,
# VPN transport, or rule-evaluation path. Broad "Dns*" and "Filter*" prefixes
# also matched UI helpers, remote source managers, and publisher scripts,
# causing unrelated list/license changes to launch a 40-minute VPN/DNS suite.
VPN_RUNTIME_CLASS_FILES = {
    "DnsDohHttpCodec.kt",
    "DnsProxy.kt",
    "DnsQueryPolicy.kt",
    "DnsResponseCache.kt",
    "DnsTcpPacket.kt",
    "DnsTcpSessionManager.kt",
    "DnsTlsHostValidator.kt",
    "FilterCacheStore.kt",
    "FilterRedirectPolicy.kt",
    "FilterRuleComposer.kt",
    "FilterRuleParser.kt",
    "FilterStartupGate.kt",
}

VPN_RUNTIME_CLASS_PREFIXES = (
    "GuardianVpn",
    "Vpn",
    "ProtectionRestore",
    "ProtectionForegroundRestoreRetryPolicy",
    "ForegroundAppMonitor",
    "AppForegroundPauseSettings",
    "InstalledAppInventory",
)


def requires_full_vpn_runtime(paths: list[str]) -> bool:
    for path in paths:
        if path in VPN_RUNTIME_EXACT or path.startswith(VPN_RUNTIME_PREFIXES):
            return True
        if path.startswith("android/app/src/main/java/com/guardian/adblock/"):
            filename = path.rsplit("/", 1)[-1]
            if filename in VPN_RUNTIME_CLASS_FILES:
                return True
            if filename.endswith(".kt") and filename.startswith(VPN_RUNTIME_CLASS_PREFIXES):
                return True
    return False


def main() -> int:
    paths = [line.strip() for line in sys.stdin if line.strip()]
    print("required" if requires_full_vpn_runtime(paths) else "not_required")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
