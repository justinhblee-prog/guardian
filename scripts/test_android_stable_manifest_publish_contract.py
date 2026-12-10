from pathlib import Path
import re
import subprocess
import textwrap
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/android-production-release.yml"


class StableManifestPublishContractTests(unittest.TestCase):
    def test_release_channel_inputs_keep_beta_private_by_default(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("release_channel:", source)
        self.assertIn("options: [beta, stable]", source)
        self.assertIn("default: stable", source)
        self.assertIn("beta_public_to_users:", source)
        beta_input = source.split("beta_public_to_users:", 1)[1].split("version_name:", 1)[0]
        self.assertIn("default: false", beta_input)
        self.assertIn("GUARDIAN_BETA_PUBLIC_TO_USERS: ${{ inputs.beta_public_to_users || false }}", source)
        self.assertIn("case \"$GUARDIAN_RELEASE_CHANNEL\" in", source)
        self.assertIn("BETA versionName must end in -beta or -beta.N.", source)

    def test_release_preflight_requires_the_live_neon_oidc_publisher(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        preflight = source.split("  production-preflight:", 1)[1].split("  production-release:", 1)[0]
        self.assertIn("id-token: write", preflight)
        self.assertIn("Verify deployed Neon release publisher is ready", preflight)
        self.assertIn("audience=guardian-update-publish", preflight)
        self.assertIn("/v1/admin/updates", preflight)
        self.assertIn("Deploy the latest guardianapi function before publishing BETA/STABLE.", preflight)

    def test_selected_channel_publishes_both_free_and_paid_manifests(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        release = source.split("  production-release:", 1)[1]
        self.assertIn("id-token: write", release)
        self.assertIn("Publish signed BETA/STABLE manifests for FREE and PAID", release)
        self.assertIn("for TRACK in FREE PAID; do", release)
        self.assertIn('"channel": channel', release)
        self.assertIn('"publicToUsers": channel == "beta" and beta_public.lower() == "true"', release)
        self.assertIn("/v1/admin/updates/upload-url", release)
        self.assertIn("/v1/admin/updates/publish", release)
        self.assertIn('"$API_BASE/v1/admin/updates"', release)
        self.assertIn("must exceed every published channel versionCode", release)
        self.assertIn("/v1/updates/$CHANNEL?track=$TRACK", release)
        self.assertIn("Neon ${CHANNEL^^} FREE and PAID manifests: published and read-back verified", release)

    def test_manifest_publisher_shell_and_embedded_python_are_syntax_valid(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        step = source.split("- name: Publish signed BETA/STABLE manifests for FREE and PAID", 1)[1]
        step = step.split("\n      - name:", 1)[0]
        run = step.split("        run: |", 1)[1]
        script = textwrap.dedent(run)
        result = subprocess.run(["bash", "-n"], input=script, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        python_blocks = re.findall(r"<<'PY'\n(.*?)\nPY", script, flags=re.DOTALL)
        self.assertGreaterEqual(len(python_blocks), 4)
        for index, block in enumerate(python_blocks):
            with self.subTest(block=index):
                compile(block, f"<stable-publisher-{index}>", "exec")

    def test_oidc_publisher_round_trip_verifies_exact_apk_hash_and_beta_prerelease(self):
        source = WORKFLOW.read_text(encoding="utf-8")
        release = source.split("  production-release:", 1)[1]
        self.assertIn("audience=guardian-update-publish", release)
        self.assertIn("GUARDIAN_UPDATE_OIDC_TOKEN", release)
        self.assertIn("hashlib.sha256(copy).digest() == hashlib.sha256(original).digest()", release)
        self.assertIn('if [[ "$GUARDIAN_RELEASE_CHANNEL" == "beta" ]]; then RELEASE_FLAGS+=(--prerelease); fi', release)


if __name__ == "__main__":
    unittest.main()
