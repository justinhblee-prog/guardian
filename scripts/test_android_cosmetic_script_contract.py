from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
BROWSER = ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianBrowserActivity.kt"
SCRIPT = ROOT / "android/app/src/main/java/com/guardian/adblock/CosmeticFilterScript.kt"
WEBVIEW_TEST = ROOT / "android/app/src/androidTest/java/com/guardian/adblock/CosmeticFilterWebViewTest.kt"


class AndroidCosmeticScriptContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.browser = BROWSER.read_text(encoding="utf-8")
        cls.script = SCRIPT.read_text(encoding="utf-8")
        cls.webview_test = WEBVIEW_TEST.read_text(encoding="utf-8")

    def test_browser_uses_the_same_injection_script_as_instrumentation(self):
        self.assertIn("CosmeticFilterScript.build(css =", self.browser)
        self.assertIn("fun build(css: String): String", self.script)
        self.assertIn("CosmeticFilterScript.build(css)", self.webview_test)

    def test_unclassified_advertisement_labels_are_removed_conservatively(self):
        self.assertIn("'advertisement', 'advertisement space'", self.script)
        self.assertIn("labelCandidate.textContent", self.script)
        self.assertIn("labelRect.width >= 160", self.script)
        self.assertIn("labelRect.height >= 35 && labelRect.height <= 600", self.script)
        self.assertIn("labelCandidate.matches('main, article')", self.script)
        self.assertIn("adMarkerSelector", self.script)
        self.assertIn("hasOnlyAdContent(candidate)", self.script)
        self.assertIn("return isAdOnlyBranch(element)", self.script)
        self.assertIn("attributeFilter: ['src', 'id', 'class', 'data-ad-slot', 'data-ad-client', 'data-ad-unit', 'data-ad-status']", self.script)
        self.assertIn("Expected unclassified Advertisement label placeholder to collapse", self.webview_test)
        self.assertIn("The empty outer ad wrapper must collapse too", self.webview_test)
        self.assertIn('id="ad-outer-wrapper"', self.webview_test)

    def test_late_dom_mutations_are_scanned_without_replacing_existing_observer(self):
        self.assertIn("window.__guardianAdLabelObserver.disconnect()", self.script)
        self.assertIn("new MutationObserver", self.script)
        self.assertIn("childList: true, subtree: true, characterData: true", self.script)
        self.assertIn("requestAnimationFrame", self.script)

    def test_legitimate_article_and_unmarked_layout_remain_visible_in_webview_fixture(self):
        self.assertIn('id="legitimate-content"', self.webview_test)
        self.assertIn('id="ordinary-layout"', self.webview_test)
        self.assertIn("Legitimate article content must remain visible", self.webview_test)
        self.assertIn("Unmarked layout must remain visible", self.webview_test)


if __name__ == "__main__":
    unittest.main()
