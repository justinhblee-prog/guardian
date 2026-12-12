from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_dns_probe_domain import extract_probe_domain


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts/verify_android_vpn_emulator.sh"
SERVICE = ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianVpnService.kt"


class AndroidEncryptedDnsE2EContractTests(unittest.TestCase):
    def test_emulator_fixture_matches_the_legacy_apk_upgrade_baseline(self):
        install_script = (ROOT / "scripts/verify_android_emulator.sh").read_text(encoding="utf-8")
        vpn_script = SCRIPT.read_text(encoding="utf-8")
        self.assertIn('<string name="upstream_dns">10.0.2.3</string>', install_script)
        self.assertIn('<boolean name="security_filter_enabled" value="true" />', install_script)
        self.assertIn('filter_auto_update_default_off_v1" value="true"', install_script)
        self.assertIn('Cloudflare · IPv4 · 1.1.1.1', vpn_script)
        self.assertIn("Legacy APK did not retain its expected default security-filter state.", vpn_script)
        self.assertNotIn("Unapproved threat-intelligence feed must remain disabled", vpn_script)

    def test_shared_preferences_sed_patterns_escape_xml_closing_tag_delimiters(self):
        source = SCRIPT.read_text(encoding="utf-8")
        self.assertGreaterEqual(source.count(r'<\/string>'), 3)
        self.assertNotIn(r'</string>.*/', source)

    def test_new_commit_supersedes_stale_android_run_for_same_pr(self):
        workflow = (ROOT / ".github/workflows/android-apk.yml").read_text(encoding="utf-8")
        self.assertIn(
            "group: ${{ github.workflow }}-${{ github.event.pull_request.number || github.ref }}",
            workflow,
        )
        self.assertIn(
            "cancel-in-progress: ${{ github.event_name == 'pull_request' }}",
            workflow,
        )
        self.assertNotIn("cancel-in-progress: false", workflow)

    def test_native_spinner_rows_are_selected_by_visible_bounds(self):
        source = SCRIPT.read_text(encoding="utf-8")
        self.assertIn("tap_spinner_item()", source)
        self.assertIn('tap_spinner_item "Cloudflare · IPv4 · 1.1.1.1"', source)
        self.assertIn('tap_spinner_item "$option"', source)
        self.assertIn('node.attrib.get("text","").strip() == sys.argv[1]', source)

    def test_hagezi_pro_e2e_uses_the_real_profile_change_callback(self):
        source = SCRIPT.read_text(encoding="utf-8")
        phase = source.split("run_hagezi_pro_profile_dns() {", 1)[1].split(
            "\n}", 1
        )[0]
        self.assertIn('tap_content_description "설정"', phase)
        self.assertIn('tap_content_description "필터링 설정"', phase)
        self.assertIn('tap_spinner_item "HaGeZi Pro · 매우 강력"', phase)
        self.assertNotIn('tee shared_prefs/guardian_settings.xml', phase)
        self.assertIn("profile-change download callback", phase)
        self.assertIn("SharedPreferences.apply() updates the in-memory value immediately", phase)
        self.assertIn("for attempt in $(seq 1 20)", phase)
        self.assertIn("Starting filter update for hagezi_pro", phase)
        self.assertIn("preference-file flush", phase)

    def test_hagezi_dns_probe_accepts_all_filter_parser_host_formats(self):
        source = SCRIPT.read_text(encoding="utf-8")
        phase = source.split("run_hagezi_pro_profile_dns() {", 1)[1].split(
            "\n}", 1
        )[0]
        self.assertIn("extract_dns_probe_domain.py", phase)
        self.assertIn('SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"', source)
        self.assertIn('python3 "$SCRIPT_DIR/extract_dns_probe_domain.py"', phase)
        self.assertNotIn('python3 "$ROOT/extract_dns_probe_domain.py"', phase)
        self.assertIn('run-as "$PACKAGE" cat "$APP_DATA/files/$MAIN_CACHE"', phase)
        self.assertIn("cache_content", phase)
        self.assertIn('if [[ -z "$probe_domain" ]]; then', phase)
        self.assertNotIn('run-as "$PACKAGE" awk', phase)
        self.assertNotIn("grep -m 1 -E", phase)
        self.assertIn('dns_[^"]*_blocked', phase)
        self.assertIn('uniqueProbe=$probe_query', phase)
        self.assertIn('probe_query="ci-${GITHUB_RUN_ID:-test}-${RANDOM}.${probe_domain}"', phase)
        self.assertIn('PING $probe_query (', phase)
        self.assertNotIn('name="dns_blocked"', phase)

    def test_emulator_network_preflight_recovers_a_route_less_virtual_wifi(self):
        source = (ROOT / "scripts/verify_android_emulator.sh").read_text(encoding="utf-8")
        phase = source.split("wait_for_network() {", 1)[1].split(
            "\n}\nset_verification_stage network_preflight", 1
        )[0]
        self.assertIn("attempt % 10 == 0 && attempt < 30", phase)
        self.assertIn("svc wifi disable", phase)
        self.assertIn("svc wifi enable", phase)

    def test_dot_and_doh_protect_the_raw_socket_before_tls_wrapping(self):
        source = SERVICE.read_text(encoding="utf-8")
        dot = source.split("private fun forwardDnsOverTls", 1)[1].split(
            "private fun forwardDnsOverHttps", 1
        )[0]
        doh = source.split("private fun forwardDnsOverHttps", 1)[1].split(
            "private fun createNotificationChannel", 1
        )[0]
        for block in (dot, doh):
            self.assertIn("val protectedSocket = Socket()", block)
            bind_index = block.index("protectedSocket.bind(InetSocketAddress(0))")
            protect_index = block.index("protect(protectedSocket)")
            connect_index = block.index("protectedSocket.connect(")
            tls_wrap_index = block.index("factory.createSocket(protectedSocket,")
            self.assertLess(bind_index, protect_index)
            self.assertLess(protect_index, connect_index)
            self.assertLess(connect_index, tls_wrap_index)
            self.assertIn("if (!protect(protectedSocket))", block)
            self.assertIn("vpnPrepared=", block)
            self.assertNotIn("protect(socket)", block)

    def test_emulator_exercises_real_dot_and_doh_upstream_queries(self):
        source = SCRIPT.read_text(encoding="utf-8")
        self.assertIn('verify_encrypted_upstream_transport "dot" "DNS-over-TLS · 암호화/853"', source)
        self.assertIn('verify_encrypted_upstream_transport "doh" "DNS-over-HTTPS · 암호화/443"', source)
        self.assertIn("업스트림 연결 테스트", source)
        self.assertIn("upstream_test_success", source)
        self.assertIn("upstream_test_transport", source)
        self.assertIn("Encrypted DNS upstream live query passed", source)


    def test_hagezi_probe_domain_extractor_matches_parser_host_formats(self):
        self.assertEqual(
            extract_probe_domain(["||ads.example.test^$important"]),
            "ads.example.test",
        )
        self.assertEqual(
            extract_probe_domain(["127.0.0.1 localhost ads.example.test"]),
            "ads.example.test",
        )
        self.assertIsNone(
            extract_probe_domain(["@@||allowed.example.test^", "||192.0.2.1^"])
        )


if __name__ == "__main__":
    unittest.main()
