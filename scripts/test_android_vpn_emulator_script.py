#!/usr/bin/env python3
"""Regression guards for Android emulator XML capture and VPN/DNS E2E claims."""

from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
MAIN_ACTIVITY = (
    ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"
).read_text(encoding="utf-8")


class AndroidVpnEmulatorScriptRegressionTests(unittest.TestCase):

    def test_reboot_recovery_is_a_separate_final_runtime_phase(self):
        self.assertIn("run_android_reboot_recovery() {", SCRIPT)
        self.assertIn(
            'guardian_e2e_run_phase "android_reboot_vpn_recovery" "run_android_reboot_recovery"',
            SCRIPT,
        )
        self.assertLess(
            SCRIPT.index('guardian_e2e_run_phase "home_protection_stop_toggle"'),
            SCRIPT.index('guardian_e2e_run_phase "android_reboot_vpn_recovery"'),
        )
        reboot_phase = SCRIPT.split("run_android_reboot_recovery() {", 1)[1].split("\n}", 1)[0]
        for marker in (
            "protection_restore_requested",
            "protection_recovery_requested_at",
            "adb_cmd reboot",
            "sys.boot_completed",
            "protection_active",
            "dns_queries",
            "dns_blocked",
            "doubleclick.net",
            "dump_vpn_diagnostics",
        ):
            self.assertIn(marker, reboot_phase)

    def test_android_workflow_uses_selective_vpn_scope_and_independent_layout_validation(self):
        workflow = (
            ROOT / ".github/workflows/android-apk.yml"
        ).read_text(encoding="utf-8")
        scope = workflow.split(
            "      - name: Determine whether Android runtime verification is required",
            1,
        )[1].split("\\n      - name:", 1)[0]
        self.assertIn("python3 scripts/android_vpn_runtime_scope.py", scope)
        self.assertIn('required=true', scope)
        self.assertIn('required=false', scope)
        self.assertIn('== "required"', scope)
        self.assertIn('== "not_required"', scope)
        vpn_step = workflow.split(
            "      - name: Verify Guardian VPN and DNS end-to-end", 1
        )[1].split("      - name: Verify adaptive Android layouts", 1)[0]
        self.assertIn("steps.android_runtime_scope.outputs.required == 'true'", vpn_step)
        responsive_step = workflow.split(
            "      - name: Verify adaptive Android layouts", 1
        )[1].split("      - name: Verify cosmetic ad-slot rendering", 1)[0]
        self.assertIn("steps.android_emulator_install.outcome == 'success'", responsive_step)
        self.assertNotIn("steps.android_vpn_e2e.outcome == 'success'", responsive_step)

    def test_cr_filter_does_not_delete_lowercase_r(self):
        backslash = chr(92)
        self.assertNotIn("tr -d '" + backslash * 2 + "r'", SCRIPT)
        self.assertIn("tr -d '" + backslash + "r'", SCRIPT)

    def test_emulator_boot_wait_strips_carriage_return_from_getprop(self):
        workflow = (
            ROOT / ".github/workflows/android-apk.yml"
        ).read_text(encoding="utf-8")
        backslash = chr(92)
        self.assertIn("getprop sys.boot_completed", workflow)
        self.assertIn("tr -d '" + backslash + "r'", workflow)
        self.assertNotIn("tr -d '" + backslash * 2 + "r'", workflow)

    def test_android_smoke_log_capture_recovers_offline_adb_and_filters_noise(self):
        emulator_script = (
            ROOT / "scripts/verify_android_emulator.sh"
        ).read_text(encoding="utf-8")
        self.assertIn("recover_adb_transport() {", emulator_script)
        self.assertIn("adb_cmd reconnect offline || true", emulator_script)
        self.assertIn("adb_cmd kill-server || true", emulator_script)
        self.assertIn("set_verification_stage log_capture", emulator_script)
        self.assertIn(
            "adb_cmd logcat -d -t 1500 -s AndroidRuntime:E ActivityManager:I",
            emulator_script,
        )
        self.assertIn("for attempt in 1 2; do", emulator_script)
        self.assertIn(
            'python3 scripts/verify_guardian_crash_log.py "$logcat_file"',
            emulator_script,
        )
        self.assertLess(
            emulator_script.index("set_verification_stage app_launch"),
            emulator_script.index("set_verification_stage log_capture"),
        )
        self.assertLess(
            emulator_script.index("set_verification_stage log_capture"),
            emulator_script.index("set_verification_stage complete"),
        )

    def test_pr_verification_workflows_supersede_stale_runs_only_for_same_workflow(self):
        for workflow_name in (
            "android-apk.yml",
            "guardian-engineering-orchestrator.yml",
            "guardian.yml",
            "guardian-git-automation.yml",
            "android-production-release.yml",
            "chrome-extension.yml",
            "chrome-mv3.yml",
            "filter-distribution.yml",
            "license-api.yml",
            "windows-build.yml",
            "windows-engine.yml",
            "windows-signing-tool-validation.yml",
        ):
            workflow = (
                ROOT / ".github/workflows" / workflow_name
            ).read_text(encoding="utf-8")
            self.assertIn(
                "group: ${{ github.workflow }}-${{ github.event.pull_request.number || github.ref }}",
                workflow,
                workflow_name,
            )
            self.assertIn(
                "cancel-in-progress: ${{ github.event_name == 'pull_request' }}",
                workflow,
                workflow_name,
            )
            self.assertNotIn("cancel-in-progress: false", workflow, workflow_name)

    def test_vpn_failure_diagnostics_discover_android_service_name(self):
        helper = SCRIPT.split("dump_vpn_diagnostics() {", 1)[1].split(
            "\n}", 1
        )[0]
        self.assertIn("dumpsys -l", helper)
        self.assertIn('tolower($0) ~ /vpn/', helper)
        self.assertIn('dumpsys connectivity', helper)
        self.assertNotIn("adb_cmd shell dumpsys vpn", SCRIPT)

    def test_workflow_vpn_diagnostics_capture_discovered_service_and_connectivity(self):
        workflow = (
            ROOT / ".github/workflows/android-apk.yml"
        ).read_text(encoding="utf-8")
        self.assertIn("capture dumpsys-services adb shell dumpsys -l", workflow)
        self.assertIn("capture connectivity adb shell dumpsys connectivity", workflow)
        self.assertIn('capture vpn-service adb shell dumpsys "$VPN_DUMPSYS_SERVICE"', workflow)
        self.assertNotIn("capture vpn adb shell dumpsys vpn", workflow)

    def test_runner_dns_discovery_excludes_loopback_before_emulator_launch(self):
        workflow = (
            ROOT / ".github/workflows/android-apk.yml"
        ).read_text(encoding="utf-8")
        # A bracketed dot avoids YAML/shell double-escaping of the ERE.
        self.assertIn("grep -Ev '^127[.]'", workflow)
        self.assertIn("$2 !~ /^127[.]/", workflow)
        import subprocess
        sample = "127.0.0.53\n168.63.129.16\n10.0.0.2\n"
        result = subprocess.run(
            ["grep", "-Ev", "^127[.]"],
            input=sample,
            text=True,
            capture_output=True,
            check=True,
        )
        self.assertEqual(result.stdout.splitlines(), ["168.63.129.16", "10.0.0.2"])
        resolv_conf = (
            "nameserver 127.0.0.53\n"
            "nameserver 168.63.129.16\n"
            "nameserver 10.0.0.2\n"
        )
        fallback = subprocess.run(
            ["awk", '$1 == "nameserver" && $2 !~ /^127[.]/ { print $2 }'],
            input=resolv_conf,
            text=True,
            capture_output=True,
            check=True,
        )
        self.assertEqual(fallback.stdout.splitlines(), ["168.63.129.16", "10.0.0.2"])

    def test_ui_dump_helper_parses_xml_before_returning_it(self):
        helper = SCRIPT.split("dump_ui_hierarchy() {", 1)[1].split("tap_checkbox() {", 1)[0]
        self.assertIn("ET.fromstring", helper)
        self.assertIn("'</hierarchy>'", helper)

    def test_premium_reads_use_the_validated_capture_helper(self):
        start = SCRIPT.index('echo "Verifying the dedicated Guardian Premium menu')
        end = SCRIPT.index("# Exercise a real Activity recreation", start)
        premium = SCRIPT[start:end]
        self.assertNotIn("tr -d", premium)
        self.assertNotIn("adb_cmd shell cat /sdcard/guardian-window.xml", premium)
        for name in ("premium_xml", "premium_license_xml", "premium_features_xml"):
            self.assertIn(
                name + '="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"',
                premium,
            )

    def test_premium_scroll_assertion_checks_real_viewport_and_source_copy(self):
        self.assertIn('resolve_scroll_view_swipe "$premium_features_xml" up', SCRIPT)
        self.assertIn("Premium ScrollView did not change", SCRIPT)
        self.assertIn("Premium feature text is not fully inside the visible scroll viewport", SCRIPT)
        title = "피싱 링크·APK 위험 신호 검사"
        status = "URL 휴리스틱 및 APK Manifest/DEX 문자열 정적 검사 구현 · 실기기 검증 대기"
        self.assertIn('expected=(', SCRIPT)
        self.assertIn('"' + title + '"', SCRIPT)
        self.assertIn('"' + status + '"', SCRIPT)
        self.assertIn(
            'Triple("' + title + '", "오프라인 URL 휴리스틱과 APK Manifest·서명·DEX API 문자열 분석", "' + status + '")',
            MAIN_ACTIVITY,
        )

    def test_expanded_filter_editor_restores_position_when_scroll_y_is_zero(self):
        start = MAIN_ACTIVITY.index("val shouldRestoreRuleEditorPosition")
        end = MAIN_ACTIVITY.index("requestNotificationPermissionIfNeeded()", start)
        restore = MAIN_ACTIVITY[start:end]
        self.assertIn("restoredRuleDraft != null", restore)
        self.assertIn('restoredTab == "settings" && ruleEditorExpandedOnBuild', restore)
        self.assertIn("(restoredScrollY > 0 || shouldRestoreRuleEditorPosition)", restore)
        self.assertIn("if (shouldRestoreRuleEditorPosition)", restore)
        self.assertIn("ruleEditor=$shouldRestoreRuleEditorPosition", restore)

    def test_dns_pass_summary_does_not_claim_custom_rule_before_its_test(self):
        pass_line = next(
            line for line in SCRIPT.splitlines()
            if line.startswith('echo "VPN E2E passed:')
        )
        self.assertNotIn("custom", pass_line.lower())
        self.assertNotIn("Custom blocked lookup:", SCRIPT[:SCRIPT.index(pass_line)])

    def test_foreground_auto_pause_confirms_disclosure_before_persisted_state_check(self):
        start = SCRIPT.index(
            'tap_content_description "선택 앱 실행 중 VPN 자동 일시중지"'
        )
        end = SCRIPT.index(
            'echo "Launching the selected app. Guardian must close the VPN tunnel."',
            start,
        )
        enable_flow = SCRIPT[start:end]
        self.assertIn(
            'dump_ui_hierarchy /sdcard/guardian-auto-pause-confirmation.xml',
            enable_flow,
        )
        self.assertIn('"기기 전체 VPN 일시중지"', enable_flow)
        self.assertIn('"활성화"', enable_flow)
        self.assertIn('tap_text "활성화"', enable_flow)
        self.assertLess(
            enable_flow.index('tap_text "활성화"'),
            enable_flow.index('prefs="$(read_prefs)"'),
        )

    def test_foreground_compatibility_uses_the_current_build_version(self):
        workflow = (
            ROOT / ".github/workflows/android-apk.yml"
        ).read_text(encoding="utf-8")
        vpn_step = workflow.split(
            "      - name: Verify Guardian VPN and DNS end-to-end", 1
        )[1].split("      - name: Verify adaptive Android layouts", 1)[0]
        self.assertIn(
            "GUARDIAN_CURRENT_VERSION_NAME: ${{ env.GUARDIAN_VERSION_NAME }}",
            vpn_step,
        )
        self.assertIn('expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-}"', SCRIPT)
        self.assertIn("GUARDIAN_CURRENT_VERSION_NAME must be supplied", SCRIPT)
        self.assertNotIn("0.7.26-dev", SCRIPT)

    def test_rule_editor_placeholder_newline_matches_decoded_uiautomator_xml(self):
        helper = SCRIPT.split("clear_focused_edit_text() {", 1)[1].split(
            "\n}\n\nrun_app_inventory_and_navigation()", 1
        )[0]
        # ElementTree decodes the XML character reference into an actual newline.
        # The embedded Python literal must use one backslash-n, not two.
        self.assertIn('hints={"ads.example.com\\ntracker.example.net"', helper)
        self.assertNotIn('hints={"ads.example.com\\\\ntracker.example.net"', helper)

    def test_saved_custom_rule_requires_real_dns_block_evidence(self):
        start = SCRIPT.index(
            'echo "Triggering a unique domain blocked only by the saved user rule:'
        )
        end = SCRIPT.index('echo "Verifying the newly installed APK', start)
        custom_test = SCRIPT[start:end]
        self.assertIn('grep -Fq "차단 · $custom_block_domain"', custom_test)
        self.assertIn("custom_after_queries > custom_before_queries", custom_test)
        self.assertIn("custom_after_blocked > custom_before_blocked", custom_test)
        self.assertIn('PING $custom_block_domain (', custom_test)
        self.assertIn("Saved custom DNS rule passed:", custom_test)


    def test_e2e_acceptance_checks_are_separated_into_ordered_functional_phases(self):
        phase_functions = [
            "run_app_inventory_and_navigation",
            "run_live_per_app_vpn_and_dns",
            "run_package_update_recovery",
            "run_premium_entitlement_ui",
            "run_local_security_scans",
            "run_rotation_and_custom_dns_rules",
            "run_inline_filter_editor",
            "run_current_apk_navigation",
            "run_settings_and_private_updater_auth",
            "run_customer_support_center",
            "run_encrypted_dns_upstreams",
            "run_foreground_app_vpn_pause_resume",
            "run_home_protection_stop_toggle",
        ]
        phases = [
            "app_inventory_and_navigation",
            "live_per_app_vpn_exclusion_and_dns",
            "in_place_apk_update_and_vpn_recovery",
            "premium_license_and_entitlement_ui",
            "local_security_scan_flows",
            "rotation_and_custom_dns_rules",
            "inline_filter_rule_editor",
            "current_apk_navigation_compatibility",
            "settings_general_and_private_updater_auth",
            "customer_support_faq_inquiry_lookup",
            "encrypted_dns_dot_doh_live_queries",
            "foreground_app_vpn_pause_and_resume",
            "home_protection_stop_toggle",
        ]
        declarations = [SCRIPT.index(function + "() {") for function in phase_functions]
        self.assertEqual(declarations, sorted(declarations))
        calls = [SCRIPT.index('guardian_e2e_run_phase "' + phase + '"') for phase in phases]
        self.assertEqual(calls, sorted(calls))
        self.assertIn("Keep Android UI, VPN state, and persisted preferences continuous", SCRIPT)
        for phase in phases:
            self.assertIn('guardian_e2e_run_phase "' + phase + '"', SCRIPT)


    def test_encrypted_dns_phase_contains_complete_settings_navigation_and_expansion(self):
        support_start = SCRIPT.index("run_customer_support_center() {")
        encrypted_start = SCRIPT.index("run_encrypted_dns_upstreams() {")
        foreground_start = SCRIPT.index("run_foreground_app_vpn_pause_resume() {")
        support_end = SCRIPT.index(
            'echo "Customer support center FAQ, inquiry submission form, and private lookup UI passed."',
            support_start,
        )
        support_phase = SCRIPT[support_start:encrypted_start]
        encrypted_phase = SCRIPT[encrypted_start:foreground_start]
        self.assertLess(support_end, encrypted_start)
        self.assertTrue(support_phase.rstrip().endswith("}"))
        self.assertNotIn("expand_dns_upstream_settings() {", support_phase)
        self.assertIn("expand_dns_upstream_settings() {", encrypted_phase)

        helper_start = encrypted_phase.index("expand_dns_upstream_settings() {")
        helper_end = encrypted_phase.index("open_general_dns_settings() {", helper_start)
        dns_helper = encrypted_phase[helper_start:helper_end]
        self.assertTrue(dns_helper.rstrip().endswith("}"))
        self.assertIn(
            'if grep -Fq \'content-desc="DNS 업스트림 서버 · 암호화 연결 펼치기"\' <<<"$xml"; then',
            dns_helper,
        )
        self.assertIn(
            'tap_content_description "DNS 업스트림 서버 · 암호화 연결 펼치기"',
            dns_helper,
        )
        self.assertIn('ensure_text_visible "$current_label"', encrypted_phase)
        transport_helper_start = encrypted_phase.index("verify_encrypted_upstream_transport() {")
        transport_helper_end = encrypted_phase.index("\n}\n\nexpand_dns_upstream_settings", transport_helper_start)
        transport_helper = encrypted_phase[transport_helper_start:transport_helper_end]
        self.assertIn('if [[ "$transport" == "dot" || "$transport" == "doh" ]]; then', transport_helper)
        self.assertIn('ensure_text_visible "TLS 호스트 저장"', transport_helper)
        self.assertLess(transport_helper.index('if [[ "$transport" == "dot" || "$transport" == "doh" ]]; then'), transport_helper.index('ensure_text_visible "TLS 호스트 저장"'))
        transport_flow = encrypted_phase.split("\nexpand_dns_upstream_settings\n", 1)[1]
        transport_sequence = [
            'verify_encrypted_upstream_transport "tcp"',
            'open_general_dns_settings\nverify_encrypted_upstream_transport "dot"',
            'open_general_dns_settings\nverify_encrypted_upstream_transport "doh"',
            'open_general_dns_settings\necho "Live TCP, DoT, and DoH upstream resolution passed;',
        ]
        positions = [transport_flow.index(item) for item in transport_sequence]
        self.assertEqual(positions, sorted(positions))
        self.assertEqual(transport_flow.count("\nopen_general_dns_settings\n"), 3)
        self.assertTrue(encrypted_phase.rstrip().endswith("}"))
        self.assertEqual(SCRIPT.count("run_encrypted_dns_upstreams() {"), 1)

    def test_e2e_exit_report_records_first_failed_phase_line_and_command(self):
        self.assertIn('trap \'guardian_e2e_finish "$?" "${BASH_LINENO[0]:-0}" "$BASH_COMMAND"\' EXIT', SCRIPT)
        self.assertIn("GUARDIAN_E2E_PHASE_REPORT", SCRIPT)
        self.assertIn("GUARDIAN_ANDROID_E2E_RESULT=failed", SCRIPT)
        self.assertIn("exit_code=%s line=%s command=%q", SCRIPT)
        self.assertIn("::error title=Guardian Android E2E failed::", SCRIPT)
        self.assertIn("guardian_e2e_signal SIGTERM 143", SCRIPT)
        self.assertIn("guardian_e2e_signal SIGINT 130", SCRIPT)

    def test_upgrade_fixture_persists_explicit_filter_update_off_choice(self):
        fixture = SCRIPT.split('legacy_prefs=', 1)[1].split('adb_cmd logcat -c', 1)[0]
        self.assertIn('filter_auto_update_user_choice_v1', fixture)
        self.assertIn('Legacy upgrade fixture did not persist the explicit filter-update OFF choice.', fixture)
        self.assertIn('name="filter_auto_update"[^>]*value="false"', fixture)

    def test_upgrade_fixture_stops_then_launches_app_before_package_replace(self):
        fixture = SCRIPT.index('legacy_prefs="$(read_prefs')
        stop = SCRIPT.index('adb_cmd shell am force-stop "$PACKAGE"', fixture - 400)
        write = SCRIPT.index(
            'adb_cmd shell run-as "$PACKAGE" tee shared_prefs/guardian_settings.xml',
            fixture,
        )
        launch = SCRIPT.index(
            'adb_cmd shell am start -W -n "$PACKAGE/.MainActivity"',
            write,
        )
        install = SCRIPT.index(
            "adb_cmd install -r -t android/app/build/outputs/apk/debug/app-debug.apk",
            launch,
        )
        self.assertLess(stop, fixture)
        self.assertLess(fixture, write)
        self.assertLess(write, launch)
        self.assertLess(launch, install)
        launch_checks = SCRIPT[launch:install]
        self.assertIn("filter_auto_update", launch_checks)
        self.assertIn("filter_auto_update_user_choice_v1", launch_checks)
        self.assertIn("stopped=false", launch_checks)
        self.assertNotIn('adb_cmd shell cmd package set-stopped-state', SCRIPT)

    def test_post_update_dns_assertion_uses_exact_blocked_domain_history(self):
        self.assertIn(
            'grep -Fq "차단 · guardian-after-update-${GITHUB_RUN_ID:-test}.doubleclick.net" <<<"$prefs"',
            SCRIPT,
        )
        self.assertNotIn(
            "current_queries > before_update_queries && current_blocked > before_update_blocked",
            SCRIPT,
        )


    def test_vpn_runtime_scope_skips_notification_and_ui_only_changes(self):
        import subprocess

        helper = ROOT / "scripts/android_vpn_runtime_scope.py"
        changed = (
            "android/app/src/main/java/com/guardian/adblock/GuardianEventNotifications.kt\n"
            "android/app/src/main/java/com/guardian/adblock/MainActivity.kt\n"
            "android/app/src/test/java/com/guardian/adblock/FilterUpdateNotificationDefaultsTest.kt\n"
        )
        result = subprocess.run(
            ["python3", str(helper)],
            input=changed,
            text=True,
            capture_output=True,
            check=True,
        )
        self.assertEqual(result.stdout.strip(), "not_required")
        self.assertIn("GUARDIAN_ANDROID_E2E_RESULT=skipped_non_vpn_change", SCRIPT)

    def test_vpn_runtime_scope_keeps_core_network_and_filter_engine_changes_required(self):
        import subprocess

        helper = ROOT / "scripts/android_vpn_runtime_scope.py"
        for changed_path in (
            "android/app/src/main/java/com/guardian/adblock/GuardianVpnService.kt",
            "android/app/src/main/java/com/guardian/adblock/DnsProxy.kt",
            "android/app/src/main/java/com/guardian/adblock/DnsQueryPolicy.kt",
            "android/app/src/main/java/com/guardian/adblock/FilterRuleParser.kt",
            "android/app/src/main/AndroidManifest.xml",
            "shared/filter_rules.txt",
        ):
            with self.subTest(path=changed_path):
                result = subprocess.run(
                    ["python3", str(helper)],
                    input=changed_path + "\n",
                    text=True,
                    capture_output=True,
                    check=True,
                )
                self.assertEqual(result.stdout.strip(), "required")

    def test_vpn_runtime_scope_skips_remote_filter_source_and_publisher_changes(self):
        import subprocess

        helper = ROOT / "scripts/android_vpn_runtime_scope.py"
        for changed_path in (
            "android/app/src/main/java/com/guardian/adblock/FilterListManager.kt",
            "android/app/src/main/java/com/guardian/adblock/FilterUpdateWorker.kt",
            "android/app/src/main/java/com/guardian/adblock/FilterManifestVerifier.kt",
            "server/filter-distribution/src/index.ts",
            "server/filter-distribution/scripts/update-filters.mjs",
        ):
            with self.subTest(path=changed_path):
                result = subprocess.run(
                    ["python3", str(helper)],
                    input=changed_path + "\n",
                    text=True,
                    capture_output=True,
                    check=True,
                )
                self.assertEqual(result.stdout.strip(), "not_required")


    def test_filter_cache_readiness_uses_the_names_the_app_actually_writes(self):
        manager = (
            ROOT / "android/app/src/main/java/com/guardian/adblock/FilterListManager.kt"
        ).read_text(encoding="utf-8")
        # Without this the emulator waits for a file the app stopped writing and every
        # VPN-scoped Android PR fails the preflight phase.
        for constant in (
            'internal const val CACHE_FILE = "adguard_dns_filter.txt"',
            'internal const val SECURITY_CACHE_FILE = "stevenblack_suspicious_hosts.txt"',
            'internal const val ANDROID_ADS_CACHE_FILE = "awavenue_android_ads.txt"',
        ):
            self.assertIn(constant, manager)
        self.assertIn('SECURITY_CACHE="stevenblack_suspicious_hosts.txt"', SCRIPT)
        self.assertIn('LEGACY_SECURITY_CACHE="hagezi_threat_intelligence.txt"', SCRIPT)
        cache_ready = SCRIPT.split("cache_ready() {", 1)[1].split("\n}", 1)[0]
        self.assertIn('grep -Fxq "$SECURITY_CACHE"', cache_ready)
        self.assertIn('grep -Fxq "$LEGACY_SECURITY_CACHE"', cache_ready)
        self.assertIn('grep -Fxq "$MAIN_CACHE"', cache_ready)
        self.assertIn('grep -Fxq "$ANDROID_CACHE"', cache_ready)


    def test_home_protection_control_labels_tolerate_rendered_icon_prefixes(self):
        # The Home control now renders its state icon in the label ("▶  보호 시작"),
        # which an exact string comparison silently turned into "found []".
        self.assertIn('"▶  보호 시작"', MAIN_ACTIVITY)
        self.assertIn('"■  보호 중지"', MAIN_ACTIVITY)
        self.assertIn('"↻  다시 연결"', MAIN_ACTIVITY)
        matches = SCRIPT.count('re.sub(r"^[^0-9A-Za-z가-힣]+",')
        self.assertGreaterEqual(matches, 3)
        self.assertNotIn('node.attrib.get("text","").strip() in {"보호 시작"', SCRIPT)


if __name__ == "__main__":
    unittest.main()
