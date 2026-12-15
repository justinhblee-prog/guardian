#!/usr/bin/env python3
"""Regression tests for Android VPN/DNS runtime change classification."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from android_vpn_runtime_scope import requires_full_vpn_runtime


class AndroidVpnRuntimeScopeTests(unittest.TestCase):
    def test_filter_distribution_tests_do_not_require_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                ["server/filter-distribution/test/daily-publish-workflow.test.mjs"]
            )
        )

    def test_filter_distribution_runtime_changes_require_vpn_runtime(self) -> None:
        self.assertTrue(
            requires_full_vpn_runtime(
                ["server/filter-distribution/src/publisher.mjs"]
            )
        )

    def test_shared_filter_inputs_require_vpn_runtime(self) -> None:
        self.assertTrue(requires_full_vpn_runtime(["shared/filter_rules.txt"]))

    def test_unrelated_workflow_changes_do_not_require_vpn_runtime(self) -> None:
        self.assertFalse(
            requires_full_vpn_runtime(
                [".github/workflows/guardian-daily-filter-publish-v2.yml"]
            )
        )


if __name__ == "__main__":
    unittest.main()
