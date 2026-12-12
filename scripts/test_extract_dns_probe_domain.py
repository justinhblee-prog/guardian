from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_dns_probe_domain import extract_probe_domain


class ExtractDnsProbeDomainTests(unittest.TestCase):
    def test_extracts_adblock_hostname_anchor_with_modifiers(self):
        self.assertEqual(
            extract_probe_domain(["! header", "||ads.example.test^$important"]),
            "ads.example.test",
        )

    def test_skips_rules_with_modifiers_not_supported_by_app_parser(self):
        self.assertEqual(
            extract_probe_domain([
                "||unsupported.example.test^$third-party",
                "||disabled.example.test^$badfilter",
                "||supported.example.test^$important",
            ]),
            "supported.example.test",
        )

    def test_skips_candidates_removed_by_badfilter_or_parent_allow(self):
        self.assertEqual(
            extract_probe_domain([
                "||allowed.child.example.test^",
                "@@||example.test^",
                "||disabled.example.test^",
                "||disabled.example.test^$badfilter",
                "||active.example.test^",
            ]),
            "active.example.test",
        )

    def test_important_block_precedes_parent_allow(self):
        self.assertEqual(
            extract_probe_domain([
                "@@||example.test^",
                "||important.child.example.test^$important",
            ]),
            "important.child.example.test",
        )

    def test_extracts_hosts_file_hostname_and_skips_localhost(self):
        self.assertEqual(
            extract_probe_domain(["127.0.0.1 localhost ads.example.test tracker.example.test"]),
            "ads.example.test",
        )

    def test_skips_allow_rules_ip_literals_and_non_host_rules(self):
        self.assertIsNone(
            extract_probe_domain([
                "@@||allowed.example.test^",
                "||192.0.2.1^",
                "||/path/resource^",
                "||*.wildcard.example.test^",
            ])
        )

    def test_handles_bom_crlf_and_comments(self):
        self.assertEqual(
            extract_probe_domain(["\ufeff! title\r\n", "0.0.0.0 pixel.example.test # comment"]),
            "pixel.example.test",
        )


if __name__ == "__main__":
    unittest.main()
