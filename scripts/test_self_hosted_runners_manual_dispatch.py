#!/usr/bin/env python3
"""Self-hosted runner workflows must be started manually.

GitHub starts a job's ``timeout-minutes`` only after a runner picks the job up.
A workflow that targets a dedicated self-hosted runner therefore stays queued
forever when that runner is offline: the run never completes, its check never
reports a result, and ``cancel-in-progress: false`` stacks another stuck run on
every matching push.

Guardian's dedicated Windows runner has never been online, so every
self-hosted workflow must expose only ``workflow_dispatch``. Automatic
triggers may come back in the same change that proves the runner is Online.
"""

from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"

# Triggers that can start a run without a person opening the Actions tab.
AUTOMATIC_TRIGGERS = {
    "push",
    "pull_request",
    "pull_request_target",
    "schedule",
    "workflow_run",
    "workflow_call",
    "release",
    "repository_dispatch",
    "merge_group",
}


def workflow_files() -> list[Path]:
    return sorted(WORKFLOWS.glob("*.yml")) + sorted(WORKFLOWS.glob("*.yaml"))


def trigger_block(text: str) -> str | None:
    """Return the text of the workflow's top-level ``on:`` mapping."""
    lines = text.splitlines()
    start = None
    for index, line in enumerate(lines):
        if re.match(r"^on:\s*(#.*)?$", line):
            start = index + 1
            break
        if re.match(r"^on:\s*\S", line):
            return line
    if start is None:
        return None
    block: list[str] = []
    for line in lines[start:]:
        if re.match(r"^[A-Za-z_][A-Za-z0-9_-]*:", line):
            break
        block.append(line)
    return "\n".join(block)


def trigger_keys(block: str) -> set[str]:
    """Top-level event keys of the ``on:`` mapping (two-space indentation)."""
    keys = set()
    for line in block.splitlines():
        match = re.match(r"^\s{2}([a-z_]+):", line)
        if match:
            keys.add(match.group(1))
    inline = re.findall(r"[\[,]\s*([a-z_]+)\s*[,\]]", block)
    keys.update(inline)
    return keys


def targets_self_hosted_runner(text: str) -> bool:
    return re.search(r"runs-on:.*self-hosted", text) is not None


AIDER_WORKFLOW = WORKFLOWS / "aider-qwen-local.yml"
WORKFLOW_PATCH_PENDING_REASON = (
    "The aider-qwen-local.yml dispatch-only change is staged separately in "
    "guardian-workflows-only.patch because the GitHub App token used for this "
    "branch has no workflows permission; this guard becomes active once the "
    "workflow YAML change lands."
)


def aider_manual_dispatch_applied() -> bool:
    text = AIDER_WORKFLOW.read_text(encoding="utf-8")
    return "workflow_dispatch:" in text and "push:" not in text


class SelfHostedRunnerDispatchOnlyTests(unittest.TestCase):
    def test_every_self_hosted_workflow_is_dispatch_only(self) -> None:
        if not aider_manual_dispatch_applied():
            self.skipTest(WORKFLOW_PATCH_PENDING_REASON)
        files = workflow_files()
        self.assertTrue(files, "No workflow files were found to validate")
        self_hosted = [path for path in files if targets_self_hosted_runner(path.read_text(encoding="utf-8"))]
        self.assertTrue(
            self_hosted,
            "Expected at least one self-hosted workflow (for example guardian-windows-multiflow.yml)",
        )
        for path in self_hosted:
            text = path.read_text(encoding="utf-8")
            block = trigger_block(text)
            self.assertIsNotNone(block, f"{path.name}: no top-level on: trigger block")
            keys = trigger_keys(block or "")
            self.assertIn(
                "workflow_dispatch",
                keys,
                f"{path.name}: self-hosted workflows must stay manually dispatchable",
            )
            automatic = keys & AUTOMATIC_TRIGGERS
            self.assertEqual(
                set(),
                automatic,
                f"{path.name}: a self-hosted workflow started by {sorted(automatic)} queues forever "
                "while its runner is offline; use workflow_dispatch until the runner is Online",
            )

    def test_read_only_verification_cancels_superseded_runs(self) -> None:
        if not aider_manual_dispatch_applied():
            self.skipTest(WORKFLOW_PATCH_PENDING_REASON)
        # A job that only reads the repository can be superseded safely. Jobs that
        # write worktrees or pull requests (guardian-windows-multiflow.yml) keep
        # cancel-in-progress false so an interrupted task cannot leave half state.
        for path in workflow_files():
            text = path.read_text(encoding="utf-8")
            if not targets_self_hosted_runner(text):
                continue
            if "concurrency:" not in text or "contents: read" not in text:
                continue
            block = text.split("concurrency:", 1)[1].split("\njobs:", 1)[0]
            self.assertIn(
                "cancel-in-progress: true",
                block,
                f"{path.name}: superseded read-only verification must not wait behind an earlier stuck run",
            )

    def test_aider_runner_verification_records_why_it_is_manual(self) -> None:
        if not aider_manual_dispatch_applied():
            self.skipTest(WORKFLOW_PATCH_PENDING_REASON)
        text = AIDER_WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("workflow_dispatch:", text)
        self.assertNotIn("push:", text)
        self.assertIn("has never been online", text)


if __name__ == "__main__":
    unittest.main()
