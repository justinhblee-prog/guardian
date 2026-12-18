from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
BROWSER = ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianBrowserActivity.kt"
REQUEST_FILTER = ROOT / "android/app/src/main/java/com/guardian/adblock/BrowserRequestFilter.kt"
SCRIPT = ROOT / "android/app/src/main/java/com/guardian/adblock/CosmeticFilterScript.kt"
ENGINE = ROOT / "android/app/src/main/java/com/guardian/adblock/CosmeticFilterEngine.kt"
WEBVIEW_TEST = ROOT / "android/app/src/androidTest/java/com/guardian/adblock/CosmeticFilterWebViewTest.kt"
SHARED_RULES = ROOT / "shared/filter_rules.txt"
CHROME_CSS = ROOT / "chrome-extension/cosmetic.css"
CHROME_JS = ROOT / "chrome-extension/cosmetic.js"

# Ad-serving hosts of the Korean ad networks users reported as still visible.
# Each one is a dedicated ad host; shared content CDNs are deliberately absent.
KOREAN_AD_HOSTS = (
    "adfit.kakao.com",
    "ad.daum.net",
    "dable.io",
    "mobon.net",
    "realclick.co.kr",
    "widerplanet.com",
    "exelbid.com",
    "adop.cc",
    "adcr.naver.com",
    "searchad-phinf.pstatic.net",
    "veta.naver.com",
    "tivan.naver.com",
    "ader.naver.com",
    "recoshopping.naver.com",
    "acecounter.com",
)


class AndroidCosmeticScriptContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.browser = BROWSER.read_text(encoding="utf-8")
        cls.request_filter = REQUEST_FILTER.read_text(encoding="utf-8")
        cls.script = SCRIPT.read_text(encoding="utf-8")
        cls.engine = ENGINE.read_text(encoding="utf-8")
        cls.webview_test = WEBVIEW_TEST.read_text(encoding="utf-8")
        cls.shared_rules = SHARED_RULES.read_text(encoding="utf-8")
        cls.chrome_css = CHROME_CSS.read_text(encoding="utf-8")
        cls.chrome_js = CHROME_JS.read_text(encoding="utf-8")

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

    def test_korean_ad_labels_and_networks_are_recognized_by_the_script(self):
        # Korean publishers label empty placeholders "광고"/"AD" instead of "Advertisement".
        self.assertIn("'광고', 'ad', 'ads', 'sponsored',", self.script)
        # Empty-slot collapse must recognize Korean ad-network markers, not only Google's.
        for marker in (
            "'ins.kakao_ad_area'",
            "'.kakao_ad_area'",
            "'[id^=\"kakao_ad_area\"]'",
            "'[id^=\"dablewidget\"]'",
            "'iframe[src*=\"dable.io\"]'",
            "'[id^=\"taboola\"]'",
            "'[id^=\"criteo\"]'",
            "'[id^=\"mobon\"]'",
            "'[id^=\"realclick\"]'",
            "'[id^=\"widerplanet\"]'",
            "'[id^=\"ssp-adpost\"]'",
            "'iframe[src*=\"veta.naver.com\"]'",
        ):
            self.assertIn(marker, self.script)

    def test_engine_ships_korean_ad_slot_selectors_without_generic_words(self):
        for selector in (
            '"##ins.kakao_ad_area"',
            '"##[id^=\'kakao_ad_area\']"',
            '"##[class^=\'adfit_\']"',
            '"##[id^=\'dablewidget\']"',
            '"##[class^=\'dable_\']"',
            '"##iframe[src^=\'https://api.dable.io\']"',
            '"##[id^=\'taboola\']"',
            '"##[id^=\'criteo\']"',
            '"##[id^=\'mobonDivBanner\']"',
            '"##[class^=\'realclickInner\']"',
            '"##[id^=\'widerplanet\']"',
            '"##[id^=\'ssp-adpost\']"',
            '"##ins.adsbyadop"',
        ):
            self.assertIn(selector, self.engine)
        # A bare "ad"/"광고" selector would hide real page sections.
        self.assertNotIn("\"##.ad\"", self.engine)
        self.assertNotIn("\"##[id^='ad']\"", self.engine)
        self.assertNotIn("##[class*='ad'", self.engine)

    def test_built_in_browser_blocks_ad_requests_inside_the_webview(self):
        self.assertIn("shouldInterceptRequest", self.browser)
        self.assertIn("BrowserRequestFilter.load(applicationContext)", self.browser)
        self.assertIn("filter.shouldBlockRequest(", self.browser)
        self.assertIn("isForMainFrame = request.isForMainFrame", self.browser)
        self.assertIn("WebResourceResponse", self.browser)
        self.assertIn("blockedResponse()", self.browser)
        # The bundled baseline is installed before the first navigation.
        self.assertIn("requestFilter = runCatching { BrowserRequestFilter.load(applicationContext) }", self.browser)

    def test_request_filter_keeps_allow_rules_and_explicit_navigation_safe(self):
        self.assertIn("if (isForMainFrame) return false", self.request_filter)
        self.assertIn("protocol != \"http\" && protocol != \"https\"", self.request_filter)
        self.assertIn("matchesDomainOrParent(host, userAllowed)", self.request_filter)
        self.assertIn("DomainFilter.isAllowed(host)", self.request_filter)
        self.assertIn("DomainFilter.isBlocked(host)", self.request_filter)
        self.assertIn("\"filter_rules.txt\"", self.request_filter)

    def test_shared_baseline_ships_korean_ad_hosts_but_no_shared_cdns(self):
        blocked = {
            line.strip().split("=", 1)[1]
            for line in self.shared_rules.splitlines()
            if line.strip().startswith("block=")
        }
        for host in KOREAN_AD_HOSTS:
            self.assertIn(host, blocked)
        # Shared CDNs and portals stay out: blocking them breaks ordinary browsing.
        for shared in ("daumcdn.net", "t1.daumcdn.net", "pstatic.net", "naver.com", "daum.net",
                       "s.pstatic.net", "nid.naver.com", "nlog.naver.com"):
            self.assertNotIn(shared, blocked)

    def test_chrome_extension_cosmetic_css_matches_the_android_baseline(self):
        for selector in (
            "ins.kakao_ad_area",
            ".kakao_ad_area",
            '[id^="dablewidget" i]',
            ".dable_area",
            '[id^="taboola" i]',
            '[id^="criteo" i]',
            '[id^="mobonDivBanner" i]',
            '[class^="realclickInner" i]',
            '[id^="widerplanet" i]',
            '[id^="ssp-adpost" i]',
            'iframe[src*="veta.naver.com"]',
            "ins.adsbyadop",
        ):
            self.assertIn(selector, self.chrome_css)
        self.assertIn('"광고",', self.chrome_js)

    def test_naver_first_party_ad_slots_are_named_in_engine_script_and_chrome(self):
        # Naver serves its display ads from naver.com, so the slot itself is the marker
        # and the rule must be scoped to naver.com (a generic rule would leak elsewhere).
        for selector in (
            "iframe[id$='_tgtLREC' i]",
            "[id^='nmap_' i]",
            "[id^='gfp_ad_' i]",
            "[id^='MM_homefeed_ad' i]",
            "div[id$='_AD' i]",
            ".ISSUE-BANNER-AD",
            ".MM_DA_BRANDING_BANNER_INNER",
            "[data-block-code='AD-SMART-CHANNEL']",
            "iframe[src*='recoshopping.naver.com' i]",
            "a[href^='https://siape.veta.naver.com/' i]",
            "[data-slog-content*=':nad-' i]",
            "[data-slog-content*=':pmax-' i]",
            "[id^='pc-main-ad-' i]",
            "[id^='right-ad-' i]",
            "[id^='ad_premium_area' i]",
            "[id^='ad_timeboard' i]",
            "[id^='da_public_' i]",
            "[id^='glad_ad_' i]",
            "[class^='comp_news_ad' i]",
        ):
            self.assertIn(f"naver.com##{selector}", self.engine)

        # Ordinary Naver page areas are never named: articles, menus, the news
        # correction banner and the shared shopping-result ids.
        for content in (
            "cc_clip_list",
            "MM_home_menu_container",
            "MM_DO_NOT_AD_POSITION",
            "view_type_list_finder_",
        ):
            self.assertNotIn(content, self.engine)

        for marker in (
            "'iframe[id$=\"_tgtLREC\"]'",
            "'[id^=\"nmap_\"]'",
            "'[id^=\"gfp_ad_\"]'",
            "'[id^=\"MM_homefeed_ad\"]'",
            "'[id^=\"pc-main-ad-\"]'",
            "'[id^=\"right-ad-\"]'",
            "'[id^=\"ad_timeboard\"]'",
            "'[id^=\"da_public_\"]'",
            "'[id^=\"glad_ad_\"]'",
            "'iframe[src*=\"recoshopping.naver.com\"]'",
            "'a[href^=\"https://siape.veta.naver.com/\"]'",
            "'[data-slog-content*=\":nad-\"]'",
            "'[data-slog-content*=\":pmax-\"]'",
        ):
            self.assertIn(marker, self.script)

        for selector in (
            'iframe[id$="_tgtLREC" i]',
            '[id^="nmap_" i]',
            '[id^="gfp_ad_" i]',
            '[id^="MM_homefeed_ad" i]',
            'div[id$="_AD" i]',
            ".ISSUE-BANNER-AD",
            ".MM_DA_BRANDING_BANNER_INNER",
            '[data-block-code="AD-SMART-CHANNEL"]',
            'iframe[src*="recoshopping.naver.com" i]',
            'a[href^="https://siape.veta.naver.com/" i]',
            '[data-slog-content*=":nad-" i]',
            '[data-slog-content*=":pmax-" i]',
            '[id^="pc-main-ad-" i]',
            '[id^="right-ad-" i]',
            '[id^="ad_premium_area" i]',
            '[id^="ad_timeboard" i]',
            '[id^="da_public_" i]',
            '[id^="glad_ad_" i]',
            '[class^="comp_news_ad" i]',
        ):
            self.assertIn(selector, self.chrome_css)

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
