#!/usr/bin/env python3
"""Regression tests for Android VPN/DNS runtime change classification."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from android_vpn_runtime_scope import requires_full_vpn_runtime


class AndroidVpnRuntimeScopeTests(unittest.TestCase):
    def test_filter_publisher_changes_do_not_require_android_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                [
                    "server/filter-distribution/scripts/update-filters.mjs",
                    "server/filter-distribution/test/update-filters.test.mjs",
                ]
            )
        )

    def test_remote_filter_source_manager_changes_do_not_require_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                [
                    "android/app/src/main/java/com/guardian/adblock/FilterListManager.kt",
                    "android/app/src/main/java/com/guardian/adblock/FilterUpdateWorker.kt",
                    "android/app/src/main/java/com/guardian/adblock/FilterManifestVerifier.kt",
                ]
            )
        )

    def test_dns_ui_helpers_do_not_require_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                [
                    "android/app/src/main/java/com/guardian/adblock/DnsActivitySummary.kt",
                    "android/app/src/main/java/com/guardian/adblock/DnsStatsNumberFormatter.kt",
                    "android/app/src/main/java/com/guardian/adblock/FilterDnsStatusText.kt",
                ]
            )
        )

    def test_dns_and_rule_engine_changes_require_vpn_runtime(self) -> None:
        self.assertTrue(
            requires_full_vpn_runtime(
                [
                    "android/app/src/main/java/com/guardian/adblock/DnsQueryPolicy.kt",
                ]
            )
        )
        self.assertTrue(
            requires_full_vpn_runtime(
                [
                    "android/app/src/main/java/com/guardian/adblock/FilterRuleParser.kt",
                ]
            )
        )

    def test_shared_filter_inputs_require_vpn_runtime(self) -> None:
        self.assertTrue(requires_full_vpn_runtime(["shared/filter_rules.txt"]))

    def test_vpn_service_changes_require_vpn_runtime(self) -> None:
        self.assertTrue(
            requires_full_vpn_runtime(
                ["android/app/src/main/java/com/guardian/adblock/GuardianVpnService.kt"]
            )
        )

    def test_unrelated_workflow_changes_do_not_require_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                [".github/workflows/guardian-daily-filter-publish-v2.yml"]
            )
        )


if __name__ == "__main__":
    unittest.main()
