#!/usr/bin/env python3
"""Local and CI Authenticode verification for the Windows build outputs.

The workflow used to embed the `Get-AuthenticodeSignature` check inline, so a
local build had no single command to verify the EXE/installer signatures under
the same rules. `scripts/Verify-GuardianWindowsSignatures.ps1` is that shared
path: it verifies the three build artifacts, accepts an unsigned development
build only when no signing certificate is configured and `-RequireSigned` was
not passed, and treats a configured-signing build's unsigned artifact or any
invalid/tampered signature status as a failure.
"""

from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts" / "Verify-GuardianWindowsSignatures.ps1"
WORKFLOW = ROOT / ".github" / "workflows" / "windows-build.yml"
DOCS = ROOT / "WINDOWS_BUILD_KO.md"


class VerifyGuardianWindowsSignaturesContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.script = SCRIPT.read_text(encoding="utf-8")
        cls.workflow = WORKFLOW.read_text(encoding="utf-8")
        cls.docs = DOCS.read_text(encoding="utf-8")

    def test_script_verifies_all_default_build_artifacts(self) -> None:
        self.assertIn("Get-AuthenticodeSignature", self.script)
        self.assertIn("dist/GuardianAdBlock/GuardianAdBlock.exe", self.script)
        self.assertIn("dist/GuardianDnsProxy/GuardianDnsProxy.exe", self.script)
        self.assertIn("Guardian-AdBlock-Windows-Setup-*.exe", self.script)
        self.assertIn("Test-Path", self.script)

    def test_unsigned_development_build_allowed_unless_signing_is_required(self) -> None:
        self.assertIn("$RequireSigned.IsPresent", self.script)
        self.assertIn("GUARDIAN_SIGNING_CERT_BASE64", self.script)
        self.assertIn("$signature.Status -eq 'NotSigned'", self.script)
        self.assertIn("Write-Warning", self.script)
        self.assertIn("NotSigned (a valid Authenticode signature is required)", self.script)

    def test_invalid_signature_always_fails(self) -> None:
        self.assertRegex(
            self.script,
            re.compile(r"else\s*\{[^}]*INVALID[^}]*\$failed\s*\+=", re.S),
            "Any status other than Valid/NotSigned must be collected as a failure",
        )
        self.assertIn("Guardian Windows signature verification failed", self.script)
        self.assertIn("Guardian Windows build artifact(s) not found", self.script)

    def test_script_is_verification_only_and_does_not_touch_secrets(self) -> None:
        self.assertNotIn("Set-AuthenticodeSignature", self.script)
        self.assertNotIn("Import-PfxCertificate", self.script)
        self.assertNotIn("ConvertTo-SecureString", self.script)
        self.assertNotRegex(self.script, re.compile(r"Write-(Host|Output|Warning).*GUARDIAN_SIGNING_CERT_BASE64"))

    def test_workflow_uses_the_shared_script_for_local_parity(self) -> None:
        if "Verify-GuardianWindowsSignatures.ps1" not in self.workflow:
            self.skipTest(
                "The windows-build.yml wiring is staged separately in "
                "guardian-workflows-only.patch because the GitHub App token used for "
                "this branch has no workflows permission"
            )
        self.assertNotIn("foreach ($file in $files)", self.workflow)
        self.assertIn("scripts/Verify-GuardianWindowsSignatures.ps1", self.workflow)

    def test_docs_document_the_local_verification_command(self) -> None:
        self.assertIn("Verify-GuardianWindowsSignatures.ps1", self.docs)
        self.assertIn("-RequireSigned", self.docs)


if __name__ == "__main__":
    unittest.main()
