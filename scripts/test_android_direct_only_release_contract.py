from pathlib import Path
import hashlib
import os
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/android-production-release.yml"
ANDROID_APK_WORKFLOW = ROOT / ".github/workflows/android-apk.yml"
STABLE_PUBLISH_WORKFLOW = ROOT / ".github/workflows/publish-existing-release-stable.yml"
GRADLE = ROOT / "android/app/build.gradle.kts"


class DirectOnlyProductionReleaseContractTests(unittest.TestCase):
    def test_production_release_builds_and_publishes_only_direct_apk(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        for forbidden in ("assembleRelease", "bundleRelease", "bundleDirect", "app-release.aab", "PLAY_APK", "AAB", "Google Play"):
            with self.subTest(forbidden=forbidden):
                self.assertNotIn(forbidden, source)
        self.assertIn("assembleDirect", source)
        self.assertIn("app-direct.apk", source)
        self.assertIn("guardian-android.apk", source)
        self.assertIn("guardian-android.json", source)
        self.assertIn("Publish immutable GitHub direct APK production release", source)

    def test_stable_existing_release_checksum_uses_a_real_newline(self):
        source = STABLE_PUBLISH_WORKFLOW.read_text(encoding="utf-8")
        expected = "printf '%s  %s\\n' \"$APK_CHECKSUM\" \"release/guardian-android.apk\" | sha256sum --check"
        broken = "printf '%s  %s\\\\n' \"$APK_CHECKSUM\" \"release/guardian-android.apk\" | sha256sum --check"
        self.assertIn(expected, source)
        self.assertNotIn(broken, source)

    def test_stable_checksum_command_accepts_real_file_and_digest(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            release_dir = Path(temporary_directory) / "release"
            release_dir.mkdir()
            apk = release_dir / "guardian-android.apk"
            apk.write_bytes(b"guardian stable checksum fixture")
            checksum = hashlib.sha256(apk.read_bytes()).hexdigest()
            command = (
                "printf '%s  %s\\\\n' \"$APK_CHECKSUM\" "
                "\"release/guardian-android.apk\" | sha256sum --check"
            )
            environment = dict(os.environ, APK_CHECKSUM=checksum)
            result = subprocess.run(
                ["bash", "-euo", "pipefail", "-c", command],
                cwd=temporary_directory,
                env=environment,
                text=True,
                capture_output=True,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn("release/guardian-android.apk: OK", result.stdout)


    def test_apk_checksum_manifest_uses_a_real_newline(self):
        source = ANDROID_APK_WORKFLOW.read_text(encoding="utf-8")
        expected = r"""printf '%s  %s\n' "$APK_SHA256" "$APK" | tee android/app/build/outputs/apk/debug/SHA256SUMS.txt"""
        broken = r"""printf '%s  %s\\n' "$APK_SHA256" "$APK" | tee android/app/build/outputs/apk/debug/SHA256SUMS.txt"""
        self.assertIn(expected, source)
        self.assertNotIn(broken, source)

    def test_private_dev_update_publishes_only_after_verified_mainline_e2e(self):
        source = ANDROID_APK_WORKFLOW.read_text(encoding="utf-8")
        build_job = source.split("  build-apk:", 1)[1].split("\n  publish-dev-update:", 1)[0]
        publish_job = source.split("  publish-dev-update:", 1)[1]

        self.assertIn("permissions:\n  contents: read", source)
        self.assertIn("permissions:\n      contents: read", build_job)
        self.assertNotIn("id-token: write", build_job)
        self.assertIn("persist-credentials: false", build_job)
        self.assertIn("permissions:\n      contents: write\n      id-token: write", publish_job)
        self.assertIn("needs: build-apk", publish_job)
        self.assertIn("github.ref == 'refs/heads/main'", publish_job)
        self.assertIn("github.event_name == 'push' || github.event_name == 'workflow_dispatch'", publish_job)
        self.assertIn("needs.build-apk.outputs.filter_ready == 'true'", publish_job)
        self.assertIn("needs.build-apk.outputs.runtime_scope != 'true'", publish_job)
        self.assertIn("needs.build-apk.outputs.vpn_e2e == 'success'", publish_job)
        self.assertIn("needs.build-apk.outputs.responsive == 'success'", publish_job)
        self.assertIn("needs.build-apk.outputs.browser_fixture == 'success'", publish_job)
        self.assertIn("endsWith(needs.build-apk.outputs.version_name, '-dev')", publish_job)
        self.assertIn("name: guardian-android-debug", publish_job)
        self.assertIn("for TRACK in FREE PAID; do", publish_job)
        self.assertIn("FREE and PAID update manifests are independently published and verified.", publish_job)
        self.assertIn("guardian-dev-latest", publish_job)
        self.assertIn("GUARDIAN_UPDATE_OIDC_TOKEN", publish_job)

    def test_manual_release_dispatch_is_dry_run_by_default_and_requires_preflight(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("publish_release:", source)
        self.assertIn("default: false", source)
        version_name_input = source.split("      version_name:", 1)[1].split("      version_code:", 1)[0]
        self.assertIn('default: "1.0.2"', version_name_input)
        version_code_input = source.split("      version_code:", 1)[1].split("permissions:", 1)[0]
        self.assertIn('default: "2000003"', version_code_input)
        self.assertIn("production-preflight:", source)
        preflight = source.split("  production-preflight:", 1)[1].split("  production-release:", 1)[0]
        self.assertIn("github.event_name == 'workflow_dispatch' && inputs.publish_release == true", preflight)
        self.assertIn("verify-production-approvals.mjs --from-env", source)
        self.assertIn("GUARDIAN_RELEASE_KEYSTORE_BASE64", source)
        self.assertIn("/v1/diagnostics/license-key", source)
        self.assertIn("needs: production-preflight", source)
        self.assertIn("inputs.publish_release == true", source)

    def test_production_release_uses_the_active_neon_license_api_origin(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        expected = "https://br-shiny-mountain-bi4ia7g2-guardianapi.compute.c-5.ap-southeast-1.aws.neon.tech"
        self.assertEqual(source.count("GUARDIAN_LICENSE_API_BASE_URL: " + expected), 2)
        self.assertNotIn("justin-msi.tail728035.ts.net", source)

    def test_release_channel_semver_patterns_accept_real_version_names(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        stable_line = next(line for line in source.splitlines() if "STABLE versionName must be plain semver." in line)
        beta_line = next(line for line in source.splitlines() if "BETA versionName must end in" in line)
        stable_pattern = stable_line.split("=~", 1)[1].split("]]", 1)[0].strip()
        beta_pattern = beta_line.split("=~", 1)[1].split("]]", 1)[0].strip()
        for value, pattern in (("1.0.0", stable_pattern), ("1.0.0-beta.1", beta_pattern)):
            result = subprocess.run(
                ["bash", "-c", f'value={value!r}; [[ "$value" =~ {pattern} ]]'],
                text=True, capture_output=True
            )
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_gradle_disables_non_direct_production_packaging(self):
        source = GRADLE.read_text(encoding="utf-8")
        self.assertIn('it.name in setOf("assembleRelease", "bundleRelease", "packageRelease", "bundleDirect")', source)
        self.assertIn('tasks.register("verifyDirectOnlyDistribution")', source)
        self.assertIn('listOf("assembleDirect", "packageDirect")', source)
        self.assertIn("Guardian production APK requires", source)
        self.assertIn("-PguardianFirstPartyFilterBaseUrl=", WORKFLOW.read_text(encoding="utf-8"))
        self.assertIn("-PguardianFirstPartyFilterPublicKey=", WORKFLOW.read_text(encoding="utf-8"))

    def test_signed_filter_origins_are_separated_by_publication_status(self):
        source = ANDROID_APK_WORKFLOW.read_text(encoding="utf-8")
        readiness = source.split("      - name: Check signed filter distribution readiness for mainline APKs", 1)[1].split("\n      - name: Assemble current debug APK", 1)[0]
        self.assertIn("for candidate in guardian_base; do", readiness)
        self.assertIn('echo "first_party_ready=true" >> "$GITHUB_OUTPUT"', readiness)
        self.assertIn('echo "community_ready=false" >> "$GITHUB_OUTPUT"', readiness)
        build = source.split("      - name: Assemble current debug APK for build verification", 1)[1].split("\n      - name:", 1)[0]
        self.assertIn("outputs.community_ready == 'true'", build)
        self.assertIn("outputs.first_party_ready == 'true'", build)
        gradle = GRADLE.read_text(encoding="utf-8")
        self.assertIn("GUARDIAN_FIRST_PARTY_FILTER_BASE_URL for signed Guardian-owned filters", gradle)
        self.assertIn("Community manifests are enabled only when the corresponding source", gradle)
        self.assertIn("guardianManifestBaseUrl.isBlank()", gradle)


if __name__ == "__main__":
    unittest.main()
