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
        self.assertIn("if: github.event.pull_request.number == 343", build)
        self.assertIn("PREVIOUS_RUN_ID=46233722969", build)
        self.assertIn("versionCode 77", build)
        self.assertIn("0.7.64-dev", build)
        self.assertIn("if: github.event.pull_request.number != 343", build)
        self.assertIn("Download and verify the latest published development APK", build)

    def test_pull_request_validation_never_receives_admin_token(self):
        build = job_block("build-apk")
        resolver_start = build.index("- name: Resolve the next private update channel version")
        readiness_start = build.index("- name: Verify public Neon update API readiness without admin credentials")
        resolver = build[resolver_start:readiness_start]
        self.assertIn("GUARDIAN_ADMIN_TOKEN: ${{", resolver)
        self.assertIn("secrets.GUARDIAN_ADMIN_TOKEN", resolver)
        self.assertIn("github.event_name != 'pull_request'", resolver)
        self.assertNotIn("refs/heads/feat/guardian-lifetime-license-admin-app-20261130", resolver)
        readiness_end = build.index("- name: Verify live PRO license signer readiness", readiness_start)
        readiness = build[readiness_start:readiness_end]
        self.assertNotIn("GUARDIAN_ADMIN_TOKEN", readiness)
        self.assertNotIn("/v1/admin/updates", readiness)

    def test_android_and_release_workflows_use_the_live_neon_api_origin(self):
        neon = "https://br-shiny-mountain-bi4ia7g2-guardianapi.compute.c-5.ap-southeast-1.aws.neon.tech"
        for path in (
            ".github/workflows/android-apk.yml",
            ".github/workflows/android-production-release.yml",
            ".github/workflows/guardian-neon-production-deploy.yml",
        ):
            workflow = (ROOT / path).read_text(encoding="utf-8")
            self.assertNotIn("vars.GUARDIAN_LICENSE_API_BASE_URL", workflow)
            self.assertIn(neon, workflow)
        gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn(neon, gradle)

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
        publish = job_block("publish-private-development-release")
        self.assertIn("needs: build-apk", publish)
        self.assertIn("needs.build-apk.outputs.private_version_ready == 'true'", publish)
        self.assertIn("github.ref == 'refs/heads/main'", publish)
        self.assertNotIn("github.ref == 'refs/heads/feat/guardian-lifetime-license-admin-app-20261130'", publish)
        self.assertIn("github.event_name == 'push'", publish)
        self.assertIn("inputs.channel || 'dev'", publish)
        self.assertIn("options: [dev, beta]", WORKFLOW)
        self.assertIn("branches: [main]", WORKFLOW)
        self.assertNotIn("github.event.pull_request.number != 362", job_block("build-apk"))
        self.assertIn("contents: read", publish)
        self.assertNotIn("contents: write", publish)
        self.assertIn("actions/download-artifact@v4", publish)
        self.assertIn("GUARDIAN_ADMIN_TOKEN", publish)
        self.assertIn("/v1/admin/updates/upload-url", publish)
        self.assertIn("/v1/admin/updates/publish", publish)
        self.assertIn("application/vnd.android.package-archive", publish)
        self.assertNotIn("gh release create", publish)
        self.assertNotIn("gh release upload", publish)

    def test_live_server_readiness_gates_publication_and_blocks_invalid_signer_build(self):
        build = job_block("build-apk")
        self.assertIn("update_api_ready: ${{ steps.update_api.outputs.ready }}", build)
        self.assertIn("signer_ready: ${{ steps.live_signer.outputs.ready }}", build)
        self.assertIn("private_version_ready: ${{ steps.dev_version.outputs.private_version_ready }}", build)
        update_start = build.index("- name: Verify public Neon update API readiness")
        signer_start = build.index("- name: Verify live PRO license signer readiness and pin Android key", update_start)
        update_check = build[update_start:signer_start]
        signer_check = build[signer_start:build.index("- name: Collect live RSA signer proof samples", signer_start)]
        self.assertIn("id: update_api", update_check)
        self.assertIn("continue-on-error: true", update_check)
        self.assertIn("id: live_signer", signer_check)
        self.assertNotIn("continue-on-error: true", signer_check)
        self.assertIn("scripts/verify_live_guardian_signer.py", signer_check)
        self.assertNotIn("vars.GUARDIAN_LICENSE_PUBLIC_KEY", build)
        publish = job_block("publish-private-development-release")
        self.assertIn("needs.build-apk.outputs.signer_ready == 'true'", publish)
        self.assertIn("needs.build-apk.outputs.update_api_ready == 'true'", publish)
        self.assertIn("needs.build-apk.outputs.private_version_ready == 'true'", publish)
        public_publish = job_block("publish-public-development-release")
        self.assertIn("needs.build-apk.outputs.signer_ready == 'true'", public_publish)
        self.assertIn("signer_ready: ${{ steps.live_signer.outputs.ready }}", build)
        runtime = job_block("verify-android-runtime")
        report_start = runtime.index("- name: Write final runtime verification result")
        report = runtime[report_start:runtime.index("- name: Upload final verification report", report_start)]
        self.assertIn("APK SHA-256", report)
        self.assertIn("에뮬레이터 앱 실행 및 VPN/DNS E2E", report)

    def test_production_release_requires_manual_dispatch_or_explicit_main_release_marker(self):
        workflow = (ROOT / ".github/workflows/android-production-release.yml").read_text(encoding="utf-8")
        self.assertIn("github.event_name == 'workflow_dispatch'", workflow)
        self.assertIn("github.ref == 'refs/heads/main'", workflow)
        self.assertIn("contains(github.event.head_commit.message, '[guardian-1.0-release]')", workflow)
        self.assertIn("production-release:", workflow)

    def test_release_workflows_use_the_pinned_live_license_signer_key(self):
        android_apk = (ROOT / ".github/workflows/android-apk.yml").read_text(encoding="utf-8")
        production_release = (ROOT / ".github/workflows/android-production-release.yml").read_text(encoding="utf-8")
        verifier = (ROOT / "scripts/verify_live_guardian_signer.py").read_text(encoding="utf-8")
        self.assertIn("scripts/verify_live_guardian_signer.py", android_apk)
        self.assertIn("scripts/verify_live_guardian_signer.py", production_release)
        self.assertNotIn("vars.GUARDIAN_LICENSE_PUBLIC_KEY", android_apk)
        self.assertNotIn("vars.GUARDIAN_LICENSE_PUBLIC_KEY", production_release)
        self.assertIn("EXPECTED_PUBLIC_KEY_SHA256", verifier)
        self.assertIn("GITHUB_ENV", verifier)
        self.assertIn("signerProof", verifier)

    def test_dev_channel_can_use_public_release_when_admin_token_is_unavailable(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        runtime_test = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        self.assertIn('if (developmentBuild) channelNames += "개발 (공개 Dev)"', activity)
        self.assertIn('versionName.endsWith("-dev", ignoreCase = true)', activity)
        self.assertIn('if (adminUnlocked) channelNames += listOf("베타 (Beta)", "개발 (비공개 Dev)")', activity)
        self.assertIn('"개발 (공개 Dev)" -> "public_dev"', activity)
        self.assertIn('if ((channel == "beta" || channel == "private_dev") && !adminCredentialAvailable)', activity)
        self.assertIn('else if (channel == "public_dev")', activity)
        self.assertIn("val update = DevUpdateManager.checkForUpdate", activity)
        self.assertIn("DevUpdateManager.download(this@MainActivity, update)", activity)
        self.assertIn("개발 (공개 Dev)", runtime_test)
        self.assertIn("Private update channels appeared before administrator authentication", runtime_test)

    def test_file_provider_exposes_every_app_update_cache_directory(self):
        paths = (ROOT / "android/app/src/main/res/xml/guardian_file_paths.xml").read_text(encoding="utf-8")
        self.assertIn('name="guardian_updates" path="updates/"', paths)
        self.assertIn('name="guardian_stable_updates" path="stable-updates/"', paths)
        self.assertIn('name="guardian_private_updates" path="private-updates/"', paths)
        dev = (ROOT / "android/app/src/main/java/com/guardian/adblock/DevUpdateManager.kt").read_text(encoding="utf-8")
        stable = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianStableUpdateManager.kt").read_text(encoding="utf-8")
        private = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianPrivateUpdateManager.kt").read_text(encoding="utf-8")
        self.assertIn('File(context.cacheDir, "updates")', dev)
        self.assertIn('File(context.cacheDir, "stable-updates")', stable)
        self.assertIn('File(File(context.cacheDir, "private-updates")', private)

    def test_in_app_updater_accepts_current_published_app_debug_asset_compatibly(self):
        source = (ROOT / "android/app/src/main/java/com/guardian/adblock/DevUpdateManager.kt").read_text(encoding="utf-8")
        tests = (ROOT / "android/app/src/test/java/com/guardian/adblock/DevUpdateManagerTest.kt").read_text(encoding="utf-8")
        self.assertIn('private const val LEGACY_APK_ASSET = "app-debug.apk"', source)
        self.assertIn("LEGACY_APK_ASSET -> if (apkUrl == null)", source)
        self.assertIn("candidate.apkAssetName", source)
        self.assertIn("acceptsPreviouslyPublishedAppDebugAssetWithoutWeakeningRepositoryOrTagValidation", tests)

    def test_public_release_uses_canonical_apk_asset_name_for_in_app_updater(self):
        publish = job_block("publish-public-development-release")
        self.assertIn('cp "$APK" release/guardian-android-dev.apk', publish)
        self.assertIn('"release/guardian-android-dev.apk#Guardian Android development APK"', publish)
        self.assertIn('gh release create "$TAG"', publish)
        self.assertNotIn('gh release upload "$TAG"', publish)
        self.assertIn("grep -Fx 'guardian-android-dev.apk'", publish)
        self.assertIn("grep -Fx 'guardian-android-dev.json'", publish)

    def test_android_emulator_runtime_does_not_block_private_or_public_update_publication(self):
        build = job_block("build-apk")
        runtime = job_block("verify-android-runtime")
        private_publish = job_block("publish-private-development-release")
        public_publish = job_block("publish-public-development-release")
        self.assertIn("Upload verified Android debug and source package", build)
        self.assertIn("Mark verified APK ready for public update publication", build)
        self.assertNotIn("Install and launch APK on Android emulator", build)
        self.assertIn("needs: [build-apk, publish-public-development-release]", runtime)
        self.assertIn("always()", runtime)
        self.assertIn("GUARDIAN_EXPECT_PUBLIC_DEV_UPDATE", runtime)
        self.assertIn("Collect live RSA signer proof samples for public-key reconciliation", build)
        self.assertIn("guardian-live-signer-proofs", build)
        self.assertIn("Captured six fresh public RSA signer proofs", build)
        self.assertIn("GITHUB_TOKEN: ${{ github.token }}", runtime)
        self.assertIn('Authorization": f"Bearer {token}"', runtime)
        self.assertIn("Install and launch APK on Android emulator", runtime)
        self.assertIn("needs: build-apk", private_publish)
        self.assertIn("needs: build-apk", public_publish)
        self.assertIn("needs.build-apk.outputs.signer_ready == 'true'", public_publish)
        self.assertIn("needs.build-apk.outputs.public_release_ready == 'true'", public_publish)
        self.assertNotIn("needs: verify-android-runtime", private_publish + public_publish)


    def test_feature_branch_builds_are_build_only_and_cannot_publish_updates(self):
        build = job_block("build-apk")
        resolver_start = build.index("- name: Resolve the next private update channel version")
        readiness_start = build.index("- name: Verify public Neon update API readiness", resolver_start)
        resolver = build[resolver_start:readiness_start]
        self.assertIn("github.ref == 'refs/heads/main'", resolver)
        self.assertNotIn("refs/heads/feat/guardian-lifetime-license-admin-app-20261130", resolver)
        self.assertNotIn("github.event_name == 'push' || inputs.channel == 'dev'", resolver)
        self.assertIn("resolve_guardian_private_update_version.py", resolver)
        self.assertIn('BASELINE_VERSION="0.7.67-dev"', resolver)
        self.assertIn("BASELINE_CODE=$((79 + GITHUB_RUN_NUMBER))", resolver)
        self.assertIn('echo "private_version_ready=false" >> "$GITHUB_OUTPUT"', resolver)
        private_publish = job_block("publish-private-development-release")
        self.assertIn("github.ref == 'refs/heads/main'", private_publish)
        self.assertNotIn("refs/heads/feat/guardian-lifetime-license-admin-app-20261130", private_publish)
        bundle_job = job_block("build-neon-function-bundle")
        self.assertIn("head.ref == 'fix/guardian-live-signer-key-pinning-20261130'", bundle_job)
        self.assertNotIn("publish-development-release", bundle_job)
        self.assertNotIn("publish-public-development-release", bundle_job)

    def test_neon_production_deploy_is_main_only(self):
        workflow = (ROOT / ".github/workflows/guardian-neon-production-deploy.yml").read_text(encoding="utf-8")
        self.assertIn('"on":\n  workflow_dispatch:', workflow)
        self.assertIn("if: github.ref == 'refs/heads/main'", workflow)
        self.assertNotIn("feat/guardian-lifetime-license-admin-app-20261130", workflow)

    def test_license_admin_and_private_updates_share_one_keystore_credential(self):
        admin_store = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminSessionStore.kt").read_text(encoding="utf-8")
        update_manager = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianPrivateUpdateManager.kt").read_text(encoding="utf-8")
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("GuardianAdminSessionStore.updateNeonAccessToken(context, token)", update_manager)
        self.assertIn("GuardianAdminSessionStore.save(context, token)", update_manager)
        self.assertIn("GuardianAdminSessionStore.read(context)", update_manager)
        self.assertIn("GuardianAdminSessionStore.clearAll(context)", update_manager)
        self.assertIn('LEGACY_PREFS = "guardian_update_admin_credential_v1"', update_manager)
        self.assertIn("GuardianAdminSessionStore.save(context, legacy)", update_manager)
        self.assertIn("GuardianUpdateAdminCredential.clearLegacy(context)", admin_store)
        self.assertIn("fun clearAll(context: Context)", admin_store)
        self.assertIn("공통 관리자 계정 인증", activity)
        self.assertIn("이메일 인증 링크를 요청한 다음 메일에서 링크를 누르면 Guardian 앱이 자동으로 인증합니다.", activity)
        self.assertIn("GuardianAdminApiClient.authenticate(this, token)", activity)
        self.assertIn("GuardianPrivateUpdateManager.authorize(this, token)", activity)
        self.assertNotIn("KeyGenerator", update_manager)


    def test_update_channel_chevron_is_explicitly_white_and_security_profiles_are_horizontal(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("ShapeDrawable(PathShape(arrowPath, 16f, 8f))", activity)
        self.assertIn("paint.color = Color.WHITE", activity)
        self.assertIn("setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)", activity)
        self.assertIn("setLayerInsetEnd(1, dp(14))", activity)
        self.assertIn("setPadding(dp(14), 0, dp(40), 0)", activity)
        profile_start = activity.index('val profileRow = LinearLayout(this)')
        profile_end = activity.index('body.addView(profileRow', profile_start)
        profile_row = activity[profile_start:profile_end]
        self.assertIn("orientation = LinearLayout.HORIZONTAL", profile_row)
        self.assertIn("PremiumSecurityProfile.entries.forEachIndexed", profile_row)
        self.assertIn("LinearLayout.LayoutParams(0, -2, 1f)", profile_row)


    def test_pro_status_does_not_mislabel_short_lived_token_as_license_expiry(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        scheduler = (ROOT / "android/app/src/main/java/com/guardian/adblock/LicenseRefreshScheduler.kt").read_text(encoding="utf-8")
        self.assertIn("실제 라이선스 만료·영구 여부는 서버에서 관리됩니다.", activity)
        self.assertIn("기기 서명 토큰은 24시간 유효", activity)
        self.assertIn("REFRESH_INTERVAL_HOURS = 12L", scheduler)
        self.assertNotIn('text("라이선스 유효 기간 · $expiry 까지"', activity)


    def test_emulator_disables_private_dns_before_first_filter_download(self):
        emulator_script = (ROOT / "scripts/verify_android_emulator.sh").read_text(encoding="utf-8")
        disable_private_dns = emulator_script.index("settings put global private_dns_mode off")
        install_predecessor = emulator_script.index('adb_cmd install -r -t "$PREVIOUS_APK"')
        launch_first_app = emulator_script.index("adb_cmd shell am start -n com.guardian.adblock/.MainActivity")
        self.assertLess(disable_private_dns, install_predecessor)
        self.assertLess(disable_private_dns, launch_first_app)
        for host in ("example.com", "adguardteam.github.io", "raw.githubusercontent.com", "cdn.jsdelivr.net"):
            self.assertIn(host, emulator_script)
        self.assertIn("ping -c 1 -W 2 example.com", emulator_script)
        self.assertIn('<string name="upstream_dns">10.0.2.3</string>', emulator_script)
        self.assertIn('<string name="upstream_transport">udp</string>', emulator_script)


    def test_vpn_emulator_uses_bundled_baseline_when_remote_feeds_are_unavailable(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        self.assertIn("REMOTE_FILTER_FEEDS_READY=0", vpn_script)
        self.assertIn("Continuing with the mandatory bundled baseline", vpn_script)
        self.assertIn('if [[ "$REMOTE_FILTER_FEEDS_READY" -eq 1 ]]; then', vpn_script)
        self.assertIn("SKIP: Premium network-profile automation needs remote filter caches", vpn_script)
        self.assertIn("SKIP: selected-profile cache refresh needs a remote filter feed", vpn_script)
        self.assertIn('open_settings_menu_item "일반"', vpn_script)
        self.assertIn("re-entering Settings > General", vpn_script)
        self.assertIn("after re-entering Settings > General", vpn_script)
        settings_helper = vpn_script[vpn_script.index("open_settings_menu_item()"):vpn_script.index("# Scroll the currently visible Android ScrollView")]
        self.assertIn('scroll_to_text "$target"', settings_helper)
        self.assertNotIn('tap_text "$target"', settings_helper)
        self.assertIn("Do not tap it a second time", settings_helper)
        self.assertIn("Settings category did not remain visible after activation", vpn_script)
        self.assertIn('if [[ "$title" == "앱 제외 관리" ]]; then', settings_helper)
        self.assertIn("accept_installed_app_inventory_disclosure", settings_helper)


    def test_android_license_admin_can_issue_perpetual_pro_and_reuses_shared_admin_session(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        client = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminApiClient.kt").read_text(encoding="utf-8")
        self.assertIn('listOf("7일", "30일", "90일", "365일", "영구", "직접 입력")', activity)
        self.assertIn("val lifetime = planSpinner.selectedItemPosition == 4", activity)
        self.assertIn("lifetime && days != 0", activity)
        self.assertIn('4 -> "lifetime"', activity)
        self.assertIn('.put("validDays", validDays)', client)
        self.assertIn('.put("planCode", planCode)', client)
        self.assertIn("AdminChannelAuthClient.signInWithAdminMagicLink(this, email, uri.toString())", activity)
        self.assertIn("AdminChannelAuthClient.sendAdminMagicLink(this@MainActivity, email)", activity)
        self.assertIn("GuardianAdminSessionStore.read(this@MainActivity)", activity)
        self.assertIn("GuardianAdminSessionStore.read(this)", activity)

    def test_neon_admin_auth_uses_magic_link_and_refreshable_keystore_session(self):
        auth_client = (ROOT / "android/app/src/main/java/com/guardian/adblock/AdminChannelAuthClient.kt").read_text(encoding="utf-8")
        admin_store = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminSessionStore.kt").read_text(encoding="utf-8")
        admin_api = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminApiClient.kt").read_text(encoding="utf-8")
        private_updates = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianPrivateUpdateManager.kt").read_text(encoding="utf-8")
        self.assertIn("/sign-in/magic-link", auth_client)
        self.assertIn("/magic-link/verify?token=", auth_client)
        self.assertIn("fun sendAdminMagicLink(context: Context, email: String)", auth_client)
        self.assertIn("verifyMagicLinkAndCaptureSession", auth_client)
        self.assertIn("URL(authBase + \"/magic-link/verify?token=\" + encodedToken),\n            authOrigin(apiBase)", auth_client)
        self.assertIn("private data class MagicLinkVerification(val cookie: String)", auth_client)
        self.assertIn("verification.cookie", auth_client)
        self.assertNotIn("verification.accessToken", auth_client)
        self.assertIn("verification.cookie, authOrigin(apiBase)", auth_client)
        self.assertIn("private fun authOrigin(authBase: String): String", auth_client)
        self.assertIn('setRequestProperty("Origin", trustedOrigin)', auth_client)
        self.assertIn("GuardianAdminApiException(", auth_client)
        self.assertIn("status in 300..399", auth_client)
        self.assertIn('filter { it.key.equals("Set-Cookie", true) }', auth_client)
        self.assertIn('authBase + "/token"', auth_client)
        self.assertIn("GuardianAdminSessionStore.saveNeonSession(context, jwt, cookie)", auth_client)
        self.assertIn("fun currentAccessToken(context: Context, fallbackToken: String)", auth_client)
        self.assertIn("GuardianAdminSessionStore.readNeonCookie(context)", auth_client)
        self.assertIn('setRequestProperty("Origin", trustedOrigin ?: "${url.protocol}://${url.authority}")', auth_client)
        self.assertIn('URL(authBase + "/token"), "GET", null, verification.cookie, authOrigin(apiBase)', auth_client)
        self.assertIn("private fun authOrigin(authBase: String)", auth_client)
        self.assertIn("authOrigin(apiBase)", auth_client)
        self.assertIn("fun updateNeonAccessToken(context: Context, accessToken: String)", admin_store)
        self.assertIn("GuardianAdminSessionStore.updateNeonAccessToken(context, token)", private_updates)
        self.assertIn("AdminChannelAuthClient.currentAccessToken(context, token)", admin_api)
        self.assertIn("AdminChannelAuthClient.currentAccessToken(context, token)", private_updates)

    def test_admin_magic_link_is_opened_in_guardian_without_manual_copy_paste(self):
        manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        auth_client = (ROOT / "android/app/src/main/java/com/guardian/adblock/AdminChannelAuthClient.kt").read_text(encoding="utf-8")
        self.assertIn('android:launchMode="singleTop"', manifest)
        self.assertIn('android:host="ep-green-meadow-bif55cy1.neonauth.c-5.ap-southeast-1.aws.neon.tech"', manifest)
        self.assertIn('android:path="/guardian/auth/magic-link/verify"', manifest)
        self.assertIn("override fun onNewIntent(intent: Intent)", activity)
        self.assertIn("handleAdminMagicLinkIntent(intent)", activity)
        self.assertIn("AdminChannelAuthClient.pendingAdminEmail(this)", activity)
        self.assertIn("AdminChannelAuthClient.signInWithAdminMagicLink(this, email, uri.toString())", activity)
        self.assertIn("GuardianPrivateUpdateManager.authorize(this, token)", activity)
        self.assertIn("fun pendingAdminEmail(context: Context): String?", auth_client)
        self.assertIn("fun isAdminMagicLinkUri(uri: android.net.Uri): Boolean", auth_client)
        self.assertNotIn("magicLinkInput", activity)
        self.assertNotIn("이메일 인증 링크를 붙여넣으세요", activity)
        self.assertNotIn("전체 URL을 복사해 아래에 붙여넣으세요", activity)

    def test_google_play_billing_is_excluded_from_android_1_0(self):
        manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
        license_client = (ROOT / "android/app/src/main/java/com/guardian/adblock/LicenseApiClient.kt").read_text(encoding="utf-8")
        api_compose = (ROOT / "server/license-api/docker-compose.yml").read_text(encoding="utf-8")
        self.assertNotIn("com.android.vending.BILLING", manifest)
        self.assertNotIn("com.android.billingclient", gradle)
        self.assertNotIn("verifyGooglePlayPurchase", license_client)
        self.assertNotIn("GOOGLE_PLAY_", api_compose)

    def test_android_authentication_does_not_require_fingerprint_or_samsung_services(self):
        gradle = (ROOT / "android/app/build.gradle.kts").read_text(encoding="utf-8")
        admin_store = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminSessionStore.kt").read_text(encoding="utf-8")
        manifest = (ROOT / "android/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        android_sources = "\\n".join(
            path.read_text(encoding="utf-8")
            for path in (ROOT / "android/app/src/main").rglob("*")
            if path.is_file() and path.suffix in {".kt", ".java", ".xml"}
        )
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn("지문 센서가 없거나 Samsung 휴대폰이 아니어도 되나요?", activity)
        self.assertIn("지문·얼굴 센서와 Samsung 전용 서비스는 필요하지 않습니다.", activity)

        # Guardian's admin session uses Android Keystore encryption, not a biometric gate.
        # A fingerprint sensor, Samsung framework, or BiometricPrompt is not a prerequisite.
        self.assertIn("minSdk = 26", gradle)
        self.assertIn('KeyStore.getInstance("AndroidKeyStore")', admin_store)
        self.assertIn("KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT", admin_store)
        self.assertIn("setUserAuthenticationRequired(false)", admin_store)
        self.assertNotIn("setUserAuthenticationRequired(true)", admin_store)
        for forbidden in (
            "androidx.biometric",
            "BiometricPrompt",
            "android.hardware.biometrics",
            "android.hardware.fingerprint",
            "com.samsung.android",
        ):
            self.assertNotIn(forbidden, gradle + manifest + android_sources)
        self.assertIn('android.permission.INTERNET', manifest)



    def test_premium_navigation_avoids_double_tap_and_checks_profiles_only_on_candidate_apk(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        helper_start = vpn_script.index("open_license_premium_menu() {")
        helper_end = vpn_script.index("\n}\n", helper_start)
        helper = vpn_script[helper_start:helper_end]
        self.assertIn('scroll_to_text "$category"', helper)
        self.assertNotIn('tap_content_description "$category"', helper)
        self.assertNotIn('tap_clickable_parent_of_text "$category"', helper)
        self.assertNotIn('ensure_exact_text_visible "보안 프로필"', helper)
        candidate_install = vpn_script.index('adb_cmd install -r -t android/app/build/outputs/apk/debug/app-debug.apk')
        profile_layout_check = vpn_script.index('echo "Verifying Premium profile cards remain aligned and selection stays in place."')
        self.assertLess(candidate_install, profile_layout_check)
        self.assertIn('ensure_exact_text_visible "보안 프로필"', vpn_script[profile_layout_check:])

    def test_emulator_exercises_the_real_public_dev_in_app_update_before_vpn_navigation(self):
        workflow = (ROOT / ".github/workflows/android-apk.yml").read_text(encoding="utf-8")
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        start = vpn_script.index("install_available_dev_update() {")
        end = vpn_script.index("\n}\n", start)
        helper = vpn_script[start:end]
        self.assertIn('candidates.sort(key=lambda item: item[0])', workflow)
        self.assertIn('previous_code, previous_release, previous_manifest, previous_apk_url = candidates[-2]', workflow)
        self.assertIn('target_code, target_release, target_manifest, target_apk_url = candidates[-1]', workflow)
        self.assertIn('"GUARDIAN_UPDATE_TARGET_VERSION_CODE": str(target_code)', workflow)
        self.assertIn('"GUARDIAN_UPDATE_TARGET_VERSION_NAME": target_manifest["versionName"]', workflow)
        self.assertIn('GUARDIAN_UPDATE_TARGET_VERSION_CODE', helper)
        self.assertIn('grep -Fq "새 버전 $target_name" <<<"$xml"', helper)
        self.assertIn('grep -Fq \'text="나중에"\' <<<"$xml"', helper)
        self.assertIn('The installed predecessor exposed its verified startup update dialog', helper)
        self.assertIn('open_settings_menu_item "일반"', helper)
        self.assertIn('프로그램 업데이트 확인 펼치기', helper)
        self.assertIn('프로그램 업데이트 확인 내용 펼치기', helper)
        self.assertIn('프로그램 업데이트 확인 내용 접기', helper)
        self.assertIn('다운로드 완료', helper)
        self.assertIn('appops set "$PACKAGE" REQUEST_INSTALL_PACKAGES allow', helper)
        self.assertIn('tap_text "업데이트 설치"', helper)
        self.assertIn('packageinstaller|PackageInstaller', helper)
        self.assertIn('tap_text "Install"', helper)
        self.assertNotIn('adb_cmd install -r "$GUARDIAN_CURRENT_APK"', helper)
        self.assertIn('versionCode=$target_code', helper)
        self.assertIn('versionName=$target_name', helper)
        self.assertIn('/tmp/guardian-inapp-update-verified.env', vpn_script)
        self.assertIn('install_available_dev_update', vpn_script)

    def test_emulator_checks_current_premium_phishing_url_feature_labels(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn('input swipe 540 1500 540 650 450', vpn_script)
        self.assertIn("center_x=$((width * 3 / 4))", vpn_script)
        self.assertNotIn("center_x=$((width * 19 / 20))", vpn_script)
        self.assertIn('피싱 URL 위험 신호 검사', vpn_script)
        self.assertIn('오프라인 URL 휴리스틱 검사 연결 완료 · 앱 코드 분석 미지원', vpn_script)
        self.assertNotIn('앱 코드 피싱 보호', vpn_script)
        self.assertNotIn('검사 엔진 연동 필요', vpn_script)
        self.assertNotIn('앱 코드 피싱 보호', activity)
        self.assertNotIn('검사 엔진 연동 필요', activity)
        self.assertEqual(activity.count('contentDescription = "설치 앱 권한 서명 코드 점검 열기"'), 1)

    def test_emulator_uses_the_current_shared_admin_auth_label(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        self.assertIn('text = if (adminUnlocked) "공통 관리자 인증 해제" else "공통 관리자 인증"', activity)
        self.assertIn('ensure_exact_text_visible "공통 관리자 인증"', vpn_script)
        self.assertIn("공통 관리자 인증", vpn_script)
        self.assertNotIn("관리자 채널 인증", vpn_script)

    def test_emulator_accepts_first_run_installed_app_inventory_disclosure(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        consent_start = vpn_script.index("accept_installed_app_inventory_disclosure()")
        consent_end = vpn_script.index("# The current Android navigation", consent_start)
        consent = vpn_script[consent_start:consent_end]
        self.assertIn('text="설치 앱 목록 접근 안내"', consent)
        self.assertIn('tap_text "동의하고 계속"', consent)
        self.assertIn("first-run app-inventory disclosure", consent)
        self.assertIn("accept_installed_app_inventory_disclosure", consent)
        self.assertIn("remained open after the consent action", consent)


    def test_emulator_checks_update_channel_choices_in_the_open_spinner(self):
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        self.assertIn('tap_content_description "Guardian 업데이트 채널 선택"', vpn_script)
        self.assertIn('expected={"안정 (Stable)"}', vpn_script)
        self.assertIn('expected.add("개발 (공개 Dev)")', vpn_script)
        self.assertIn('Private update channels appeared before administrator authentication', vpn_script)
        self.assertNotIn('required={"일반","프로그램 업데이트","업데이트 채널","안정 (Stable)"}', vpn_script)

    def test_development_updater_defaults_to_public_dev_and_checks_when_opened(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        policy = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianUpdateChannelPolicy.kt").read_text(encoding="utf-8")
        self.assertIn("GuardianUpdateChannelPolicy.defaultIndex(channelNames, developmentBuild)", activity)
        self.assertIn("checkButton.post {", activity)
        self.assertIn("checkButton.performClick()", activity)
        self.assertIn('"개발 (공개 Dev)"', policy)
        self.assertIn('"안정 (Stable)"', policy)

    def test_vpn_emulator_regression_runs_only_for_runtime_critical_changes(self):
        build = job_block("build-apk")
        runtime = job_block("verify-android-runtime")
        self.assertIn("runtime_required: ${{ steps.runtime_scope.outputs.required }}", build)
        scope_start = build.index("- name: Detect whether this change requires VPN/DNS emulator regression")
        next_step = build.find("\n      - name:", scope_start + len("- name: Detect whether this change requires VPN/DNS emulator regression"))
        scope_end = next_step if next_step >= 0 else len(build)
        scope = build[scope_start:scope_end]
        self.assertIn("GuardianVpnService.kt", scope)
        self.assertIn("Filter*.kt", scope)
        self.assertIn("shared/*", scope)
        path_patterns = scope[:scope.index('if [[ -n "$BASE_SHA"')]
        self.assertIn("MainActivity.kt", path_patterns)
        self.assertIn("MainActivity.kt", scope)
        self.assertIn("AdminChannelAuthClient.kt", scope)
        self.assertIn("GuardianAdminApiClient.kt", scope)
        self.assertIn("GuardianAdminSessionStore.kt", scope)
        self.assertIn("checkAppUpdateOnStartup", scope)
        self.assertIn("buildUpdates", scope)
        self.assertIn('GITHUB_HEAD_REF:-', scope)
        self.assertIn("needs.build-apk.outputs.runtime_required == 'true'", runtime)



    def test_settings_workspace_keeps_detail_content_in_accessible_scroll_container(self):
        activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")
        vpn_script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        self.assertIn('contentDescription = "설정 세부 항목 스크롤 영역"', activity)
        self.assertIn("contentScrollView = scroll", activity)
        self.assertIn("scroll.addView(", activity)
        self.assertIn("ViewGroup.LayoutParams.WRAP_CONTENT", activity)
        self.assertIn("workspace.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))", activity)
        self.assertIn("root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))", activity)
        self.assertNotIn("settingsFrame.addView(", activity)
        self.assertIn('설정 세부 항목 스크롤 영역', vpn_script)
        self.assertIn("No scrollable Android content pane was present", vpn_script)



    def test_emulator_qemu_audio_dependency_refreshes_apt_metadata_before_install(self):
        workflow = (ROOT / ".github/workflows/android-apk.yml").read_text(encoding="utf-8")
        start = workflow.index("- name: Install Android emulator audio runtime dependency")
        end = workflow.index("- name: Enable KVM access for Android emulator", start)
        dependency_step = workflow[start:end]
        self.assertIn('apt-get "${apt_options[@]}" update', dependency_step)
        self.assertIn('apt-get --no-install-recommends "${apt_options[@]}" install -y libpulse0', dependency_step)
        self.assertIn("for attempt in 1 2 3", dependency_step)
        self.assertIn("Acquire::Retries=3", dependency_step)


if __name__ == "__main__":
    unittest.main()
