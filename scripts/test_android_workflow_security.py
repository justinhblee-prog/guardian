import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = (ROOT / ".github/workflows/android-apk.yml").read_text(encoding="utf-8")


def job_block(name: str) -> str:
    jobs = WORKFLOW.split("jobs:\n", 1)[1]
    match = re.search(rf"(?m)^  {re.escape(name)}:\s*$", jobs)
    if not match:
        raise AssertionError(f"Missing workflow job: {name}")
    next_job = re.search(r"(?m)^  [A-Za-z0-9_-]+:\s*$", jobs[match.end():])
    end = match.end() + next_job.start() if next_job else len(jobs)
    return jobs[match.start():end]


class AndroidWorkflowPermissionTests(unittest.TestCase):
    def test_standalone_dns_core_smoke_compiles_ipv6_extension_parser_dependency(self):
        smoke = (ROOT / "VERIFY_ANDROID_CORE.sh").read_text(encoding="utf-8")
        ipv6_udp = (ROOT / "android/app/src/main/java/com/guardian/adblock/Ipv6Udp.kt").read_text(encoding="utf-8")
        self.assertIn("Ipv6ExtensionHeaderParser", ipv6_udp)
        self.assertIn('"$ROOT/android/app/src/main/java/com/guardian/adblock/DnsTcpPacket.kt"', smoke)
        self.assertLess(
            smoke.index('"$ROOT/android/app/src/main/java/com/guardian/adblock/DnsTcpPacket.kt"'),
            smoke.index('"$ROOT/android/app/src/main/java/com/guardian/adblock/Ipv6Udp.kt"'),
        )
    def test_workflow_default_token_is_read_only(self):
        match = re.search(r"(?m)^permissions:\n(?P<body>(?:^  [^\n]*\n)+)", WORKFLOW)
        self.assertIsNotNone(match, "top-level permissions must be explicit")
        self.assertIn("contents: read", match.group("body"))
        self.assertNotIn("contents: write", match.group("body"))

    def test_owner_upgrade_baseline_is_scoped_to_the_acceptance_pr(self):
        build = job_block("build-apk")
        self.assertIn("actions: read", build)
        self.assertIn("if: github.event.pull_request.number == 344", build)
        self.assertIn("PREVIOUS_RUN_ID=46231932150", build)
        self.assertIn("versionCode 76", build)
        self.assertIn("0.7.63-dev", build)
        self.assertIn("if: github.event.pull_request.number != 344", build)
        self.assertIn("Download and verify the latest published development APK", build)

    def test_android_build_job_cannot_publish_releases(self):
        build = job_block("build-apk")
        self.assertNotIn("contents: write", build)
        self.assertNotIn("gh release create", build)
        self.assertNotIn("gh release upload", build)

    def test_built_apk_signer_is_independently_verified_before_manifest_creation(self):
        verify_step = WORKFLOW.index("- name: Verify current APK signing certificate")
        manifest_step = WORKFLOW.index("- name: Create development update manifest")
        self.assertLess(verify_step, manifest_step)
        signer_step = WORKFLOW[verify_step:manifest_step]
        self.assertIn("apksigner", signer_step)
        self.assertIn("verify --print-certs", signer_step)
        self.assertIn("APK_SIGNER_SHA256", signer_step)
        self.assertIn("edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c", signer_step)
        self.assertIn('SIGNER_SHA256="$APK_SIGNER_SHA256"', WORKFLOW[manifest_step:])
        self.assertIn('assert manifest["signerSha256"] == os.environ["APK_SIGNER_SHA256"]', WORKFLOW[manifest_step:])

    def test_private_update_publisher_has_no_github_release_write_permission(self):
        publish = job_block("publish-development-release")
        self.assertIn("needs: build-apk", publish)
        self.assertIn("if: github.ref == 'refs/heads/main' && (github.event_name == 'push' || github.event_name == 'workflow_dispatch')", publish)
        self.assertIn("contents: read", publish)
        self.assertNotIn("contents: write", publish)
        self.assertIn("actions/download-artifact@v4", publish)
        self.assertIn("GUARDIAN_ADMIN_TOKEN", publish)
        self.assertIn("/v1/admin/updates/upload-url", publish)
        self.assertIn("/v1/admin/updates/publish", publish)
        self.assertIn("application/vnd.android.package-archive", publish)
        self.assertNotIn("gh release create", publish)
        self.assertNotIn("gh release upload", publish)


if __name__ == "__main__":
    unittest.main()
