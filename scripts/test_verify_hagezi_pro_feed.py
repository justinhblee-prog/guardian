import unittest

from scripts.verify_hagezi_pro_feed import count_android_compatible_domains


class HaGeZiProParserContractTests(unittest.TestCase):
    def test_counts_only_android_supported_dns_modifiers(self):
        feed = "\\n".join(
            [
                "||normal.example^",
                "||parser-accepted-without-caret.example",
                "||important.example^$important",
                "||all.example^$all",
                "||multi.example^$all,important",
                "||empty-suffix.example^$",
                "||context.example^$third-party",
                "||path.example^/ads/",
                "! comment",
            ]
        )
        count, unsupported = count_android_compatible_domains(feed)
        self.assertEqual(count, 6)
        self.assertEqual(unsupported, 1)

    def test_badfilter_cancels_only_the_matching_priority_variant(self):
        feed = "\\n".join(
            [
                "||ordinary.example^",
                "||ordinary.example^$badfilter",
                "||priority.example^",
                "||priority.example^$important",
                "||priority.example^$important,badfilter",
                "||still-blocked.example^",
            ]
        )
        count, unsupported = count_android_compatible_domains(feed)
        self.assertEqual(count, 2)
        self.assertEqual(unsupported, 0)

    def test_deduplicates_domains_and_strips_inline_comments(self):
        feed = "\\n".join(
            [
                "||ADS.example^ # first",
                "||ads.example^ # duplicate",
                "||tracker.example^$important",
            ]
        )
        count, unsupported = count_android_compatible_domains(feed)
        self.assertEqual(count, 2)
        self.assertEqual(unsupported, 0)


if __name__ == "__main__":
    unittest.main()
