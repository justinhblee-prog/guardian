#!/usr/bin/env python3
"""Guard the FAQ disclosure indicator against regressions to boxed chevrons."""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


class FaqTriangleContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")

    def test_faq_reuses_shared_compact_triangle(self):
        faq = self.source.split("private fun showSupportFaq()", 1)[1]
        faq = faq.split("\n    private fun ", 1)[0]
        self.assertRegex(
            faq,
            r"fun faqChevronButton\(expanded: Boolean, description: String\): TextView\s*=\s*accordionArrow\(expanded\)",
        )
        self.assertIn("dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)", faq)

    def test_faq_triangle_tracks_expanded_state(self):
        self.assertRegex(self.source, r'arrow\.text\s*=\s*if\s*\(expand\)\s*"▴"\s*else\s*"▾"')
        self.assertIn('text = if (expanded) "▴" else "▾"', self.source)

    def test_faq_indicator_is_not_a_decorative_box_or_button(self):
        helper = re.search(
            r"fun faqChevronButton\(expanded: Boolean, description: String\): TextView\s*=\s*accordionArrow\(expanded\)\.apply \{(?P<body>.*?)\n\s*\}",
            self.source,
            re.DOTALL,
        )
        self.assertIsNotNone(helper)
        body = helper.group("body")
        self.assertNotRegex(body, r"setBackground(?:Color)?\s*\(")
        self.assertNotRegex(body, r"elevation\s*=\s*[1-9]")
        self.assertIn("isClickable = false", body)
        self.assertIn("isFocusable = false", body)

    def test_other_custom_disclosures_reuse_the_same_triangle_contract(self):
        rule_editor = self.source.split("val editorToggle = accordionArrow", 1)[0][-1400:]
        self.assertIn("val editorToggle = accordionArrow(ruleEditorExpandedOnBuild)", self.source)
        self.assertIn("dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)", rule_editor + self.source.split("val editorToggle = accordionArrow", 1)[1].split("editorHeader.isClickable", 1)[0])

        update_section = self.source.split("val updateArrow = accordionArrow", 1)[1].split("body.addView(updateSection", 1)[0]
        self.assertIn("dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)", update_section)
        self.assertIn("updateArrow.text = if (expand) \"▴\" else \"▾\"", update_section)


if __name__ == "__main__":
    unittest.main()
