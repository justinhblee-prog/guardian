package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.StringReader
import org.junit.Test

class CosmeticFilterEngineTest {
    @Test fun parsesGenericAndDomainScopedHideRules() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "##.generic-ad",
            "news.example,shop.example##.ad-slot",
            "news.example##div[data-ad]",
            "! comment",
            "||ads.example^"
        ))

        assertEquals(setOf(".generic-ad"), rules.genericHide)
        assertTrue(rules.domainHideRules.any {
            it.includedDomains == setOf("news.example", "shop.example") && it.selector == ".ad-slot"
        })
        assertTrue(rules.domainHideRules.any {
            it.includedDomains == setOf("news.example") && it.selector == "div[data-ad]"
        })
    }

    @Test fun appliesRulesToExactHostAndSubdomainsOnly() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "example.com##.ad",
            "other.example##.banner"
        ))

        assertEquals(setOf(".ad"), CosmeticFilterEngine.selectorsForHost(rules, "example.com"))
        assertEquals(setOf(".ad"), CosmeticFilterEngine.selectorsForHost(rules, "www.example.com"))
        assertTrue(CosmeticFilterEngine.selectorsForHost(rules, "notexample.com").isEmpty())
    }

    @Test fun excludedDomainsLimitGenericAndScopedRules() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "##.generic-ad",
            "~shop.example##.generic-ad",
            "example.com,~news.example.com##.site-ad"
        ))

        assertEquals(setOf(".generic-ad", ".site-ad"),
            CosmeticFilterEngine.selectorsForHost(rules, "www.example.com"))
        assertEquals(setOf(".generic-ad"),
            CosmeticFilterEngine.selectorsForHost(rules, "news.example.com"))
        assertEquals(setOf(".generic-ad"),
            CosmeticFilterEngine.selectorsForHost(rules, "shop.example"))
    }

    @Test fun excludedOnlyGenericRuleAppliesOutsideItsExcludedDomains() {
        val rules = CosmeticFilterEngine.parse(listOf("~shop.example##.limited-ad"))

        assertEquals(setOf(".limited-ad"), CosmeticFilterEngine.selectorsForHost(rules, "news.example"))
        assertTrue(CosmeticFilterEngine.selectorsForHost(rules, "shop.example").isEmpty())
        assertTrue(CosmeticFilterEngine.selectorsForHost(rules, "sub.shop.example").isEmpty())
    }

    @Test fun domainExceptionCancelsMatchingGenericOrScopedSelectorForThatHost() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "##.ad",
            "news.example##.sponsor",
            "news.example#@#.ad",
            "news.example#@#.sponsor"
        ))

        assertTrue(CosmeticFilterEngine.selectorsForHost(rules, "news.example").isEmpty())
        assertEquals(setOf(".ad"), CosmeticFilterEngine.selectorsForHost(rules, "shop.example"))
    }

    @Test fun rejectsUnsafeOrMalformedSelectorsAndKeepsDnsRulesOut() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "example.com##.valid-ad",
            "example.com##.bad { display:block }",
            "example.com##div:url(https://example.com)",
            "||ads.example^",
            "example.com#?#div:has(.ad)",
            "bad_domain##.invalid"
        ))

        assertTrue(rules.domainHideRules.any {
            it.includedDomains == setOf("example.com") && it.selector == ".valid-ad"
        })
        assertTrue(rules.ignored >= 3)
    }

    @Test fun ignoresScriptletsAndExtendedProceduralSelectors() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "example.com##+js(abort-on-property-read, ad)",
            "example.com##div:contains(ad)",
            "example.com##div:has-text(ad)",
            "example.com##div:style(color:red)",
            "example.com##div:matches-css(display:block)",
            "example.com##div:has(.ad)"
        ))

        assertEquals(setOf("div:has(.ad)"),
            CosmeticFilterEngine.selectorsForHost(rules, "example.com"))
        assertEquals(5, rules.ignored)
    }

    @Test fun downloadedBroadAdSubstringSelectorsAreIgnored() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "##[class*='ad-banner']",
            "##[id*='ad-slot']",
            "##[class*='ad']",
            "##[class*='ad-container']",
            "news.example##[class$='ad-banner']",
            "##[aria-label*='advertisement']",
            "##[title*='advertisement']",
            "##div[class*='ad-unit'] > span"
        ))

        assertTrue(rules.genericHide.isEmpty())
        assertTrue(rules.domainHideRules.isEmpty())
        assertEquals(8, rules.ignored)
    }

    @Test fun tokenBoundaryAndAnchoredSelectorsRemainAccepted() {
        val rules = CosmeticFilterEngine.parse(listOf(
            "##[class^='ad-banner']",
            "##[class*=' ad-slot']",
            "##[class*='-ad-unit']",
            "##[id^='ad-container']",
            "##[class$='-ad']",
            "##[class*='my-ad-slot']",
            "##[class*='banner-ad']",
            "##[class*='adapter']",
            "##.ad-slot",
            "news.example##[data-ad-slot]"
        ))

        assertEquals(0, rules.ignored)
        assertEquals(setOf(
            "[class^='ad-banner']",
            "[class*=' ad-slot']",
            "[class*='-ad-unit']",
            "[id^='ad-container']",
            "[class$='-ad']",
            "[class*='my-ad-slot']",
            "[class*='banner-ad']",
            "[class*='adapter']",
            ".ad-slot",
            "[data-ad-slot]"
        ), CosmeticFilterEngine.selectorsForHost(rules, "news.example"))
    }

    @Test fun cachedFeedCannotReintroduceBroadAdSubstringSelectors() {
        val downloaded = CosmeticFilterEngine.parse(listOf(
            "##[class*='ad-banner']",
            "##[id*='ad-slot']",
            "news.example##[title*='advertisement']",
            "news.example##.site-sponsored"
        ))
        val combined = CosmeticFilterEngine.withBuiltInDefaults(downloaded)
        val selectors = CosmeticFilterEngine.selectorsForHost(combined, "news.example")

        assertFalse(selectors.contains("[class*='ad-banner']"))
        assertFalse(selectors.contains("[id*='ad-slot']"))
        assertFalse(selectors.contains("[title*='advertisement']"))
        assertTrue(selectors.contains(".site-sponsored"))
        assertEquals(3, combined.ignored)
    }

    @Test fun producesCssOnlyHideDeclarations() {
        val rules = CosmeticFilterEngine.parse(listOf("example.com##.ad-container"))
        val css = CosmeticFilterEngine.cssForHost(rules, "www.example.com")

        assertEquals(".ad-container { display: none !important; }", css)
        assertFalse(css.contains("<script", ignoreCase = true))
    }

    @Test fun bundledWebViewDefaultsCoverCommonAdSlotContainersAndFrames() {
        val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
        val selectors = CosmeticFilterEngine.selectorsForHost(rules, "shop.example")

        assertEquals(0, rules.ignored)
        assertTrue(selectors.contains(".ad-slot"))
        assertTrue(selectors.contains(".ad-slot-container"))
        assertTrue(selectors.contains(".advertisement-container"))
        assertTrue(selectors.contains(".advertising-slot"))
        assertTrue(selectors.contains(".ads-container"))
        assertTrue(selectors.contains("[data-ad-container]"))
        assertTrue(selectors.contains("[data-ad-placeholder]"))
        assertTrue(selectors.contains("[data-ad-empty='true']"))
        assertTrue(selectors.contains("[data-ad-status='empty']"))
        assertTrue(selectors.contains("[data-ad-status='blocked']"))
        assertTrue(selectors.contains(".ad-wrapper"))
        assertTrue(selectors.contains("[data-ad-unit]"))
        assertTrue(selectors.contains("iframe[src*='doubleclick.net']"))
        assertTrue(selectors.contains("iframe[src*='googlesyndication.com']"))
    }

    @Test fun builtInAdSlotRulesRemainActiveWhenCachedFeedIsMerged() {
        val downloaded = CosmeticFilterEngine.parse(listOf("news.example##.site-sponsored"))
        val combined = CosmeticFilterEngine.withBuiltInDefaults(downloaded)
        val selectors = CosmeticFilterEngine.selectorsForHost(combined, "news.example")

        assertTrue(selectors.contains(".advertisement"))
        assertTrue(selectors.contains("#advertisement"))
        assertTrue(selectors.contains("[id^='advertisement']"))
        assertTrue(selectors.contains(".ad-box"))
        assertTrue(selectors.contains("[id^='ad-placeholder']"))
        assertTrue(selectors.contains("[class*='-ad-placement']"))
        assertTrue(selectors.contains("[class^='adbox']"))
        assertTrue(selectors.contains("[aria-label='sponsored advertisement' i]"))
        assertTrue(selectors.contains("[aria-label$=' advertisement' i]"))
        assertTrue(selectors.contains("div:has(iframe[src*='doubleclick.net'])"))
        assertTrue(selectors.contains("div:has(ins.adsbygoogle)"))
        assertTrue(selectors.contains(".site-sponsored"))
    }

    @Test fun builtInDefaultsUseTokenBoundariesInsteadOfBroadSubstringMatches() {
        val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
        val selectors = CosmeticFilterEngine.selectorsForHost(rules, "shop.example")

        assertEquals(0, rules.ignored)
        assertEquals(selectors.size, rules.genericHideRules.size)
        // Broad substring selectors used to hide normal UI names such as
        // download-banner, head-slot, thread-unit and download-container.
        val broadSubstring = Regex("\\[(class|id)\\*=['\"]ad", RegexOption.IGNORE_CASE)
        assertTrue(
            "Default cosmetic selectors must not match a bare 'ad' substring inside another token",
            selectors.none { broadSubstring.containsMatchIn(it) }
        )
        assertFalse(selectors.contains("[class*='ad-banner']"))
        assertFalse(selectors.contains("[id*='ad-slot']"))
        assertFalse(selectors.contains("[aria-label*='advertisement' i]"))
        assertFalse(selectors.contains("[title*='advertisement' i]"))
        assertTrue(selectors.contains("[class^='ad-banner']"))
        assertTrue(selectors.contains("[class*=' ad-slot']"))
        assertTrue(selectors.contains("[class*='-ad-unit']"))
        assertTrue(selectors.contains("[id^='ad-container']"))
        assertTrue(selectors.contains("[id*='-ad-box']"))
    }

    @Test fun downloadedDomainExceptionsCanPreserveExplicitAdSlotWrappers() {
        val downloaded = CosmeticFilterEngine.parse(listOf(
            "news.example#@#.advertisement-container",
            "news.example#@#[data-ad-placeholder]"
        ))
        val combined = CosmeticFilterEngine.merge(listOf(
            CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES),
            downloaded
        ))

        val newsSelectors = CosmeticFilterEngine.selectorsForHost(combined, "news.example")
        val otherSelectors = CosmeticFilterEngine.selectorsForHost(combined, "shop.example")
        assertFalse(newsSelectors.contains(".advertisement-container"))
        assertFalse(newsSelectors.contains("[data-ad-placeholder]"))
        assertTrue(otherSelectors.contains(".advertisement-container"))
        assertTrue(otherSelectors.contains("[data-ad-placeholder]"))
    }

    @Test fun builtInWebViewRulesCoverGoogleAndUnfilledAdPlaceholders() {
        val rules = CosmeticFilterEngine.withBuiltInDefaults(
            CosmeticFilterEngine.parse(listOf("news.example##.site-sponsored"))
        )
        val selectors = CosmeticFilterEngine.selectorsForHost(rules, "news.example")

        assertTrue(selectors.contains("iframe[id^='google_ads_iframe']"))
        assertTrue(selectors.contains("div[id^='google_ads_iframe']"))
        assertTrue(selectors.contains("[id^='aswift_']"))
        assertTrue(selectors.contains(".google-auto-placed"))
        assertTrue(selectors.contains("[data-google-query-id]"))
        assertTrue(selectors.contains("[data-ad-status='unfilled']"))
        assertTrue(selectors.contains("amp-ad"))
        assertTrue(selectors.contains("ins.adsbygoogle"))
        assertTrue(selectors.contains("[aria-label='Ads']"))
    }

    @Test fun bundledWebViewDefaultsCoverKoreanAdNetworkSlots() {
        val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
        val selectors = CosmeticFilterEngine.selectorsForHost(rules, "news.example")

        assertEquals(0, rules.ignored)
        // Kakao AdFit
        assertTrue(selectors.contains("ins.kakao_ad_area"))
        assertTrue(selectors.contains(".kakao_ad_area"))
        assertTrue(selectors.contains("[id^='kakao_ad_area']"))
        assertTrue(selectors.contains("[class^='adfit_']"))
        // Dable
        assertTrue(selectors.contains("[id^='dablewidget']"))
        assertTrue(selectors.contains(".dable_area"))
        assertTrue(selectors.contains("iframe[src^='https://api.dable.io']"))
        // Taboola and Criteo
        assertTrue(selectors.contains("[id^='taboola']"))
        assertTrue(selectors.contains("[class^='taboola']"))
        assertTrue(selectors.contains("[id^='criteo']"))
        assertTrue(selectors.contains("iframe[src*='criteo.com']"))
        // Mobon, Realclick, Widerplanet
        assertTrue(selectors.contains("[id^='mobonDivBanner']"))
        assertTrue(selectors.contains("[class^='realclickInner']"))
        assertTrue(selectors.contains("iframe[src*='realclick.co.kr']"))
        assertTrue(selectors.contains("[id^='widerplanet']"))
        // Naver AdPost / SSP ad areas and Adop
        assertTrue(selectors.contains("[id^='naver_adpost']"))
        assertTrue(selectors.contains("[id^='ssp-adpost']"))
        assertTrue(selectors.contains("iframe[src*='veta.naver.com']"))
        assertTrue(selectors.contains("ins.adsbyadop"))
    }

    @Test fun bundledWebViewDefaultsCollapseNaverFirstPartyAdSlotsOnNaverHostsOnly() {
        val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
        assertEquals(0, rules.ignored)

        val naver = CosmeticFilterEngine.selectorsForHost(rules, "m.naver.com")
        // Naver serves display ads from its own hosts, so each ad component is marked.
        assertTrue(naver.any { it.contains("_tgtLREC") })
        assertTrue(naver.contains("[id^='nmap_' i]"))
        assertTrue(naver.contains("[id^='gfp_ad_' i]"))
        assertTrue(naver.contains("[id^='MM_homefeed_ad' i]"))
        assertTrue(naver.any { it.contains("_AD' i]") })
        assertTrue(naver.contains(".ISSUE-BANNER-AD"))
        assertTrue(naver.contains(".MM_DA_BRANDING_BANNER_INNER"))
        assertTrue(naver.contains("[data-block-code='AD-SMART-CHANNEL']"))
        assertTrue(naver.contains("iframe[src*='recoshopping.naver.com' i]"))
        assertTrue(naver.contains("a[href^='https://siape.veta.naver.com/' i]"))
        assertTrue(naver.contains("[data-slog-content*=':nad-' i]"))
        assertTrue(naver.contains("[id^='pc-main-ad-' i]"))
        assertTrue(naver.contains("[id^='right-ad-' i]"))
        assertTrue(naver.contains("[id^='ad_premium_area' i]"))
        assertTrue(naver.contains("[id^='ad_timeboard' i]"))
        assertTrue(naver.contains("[id^='da_public_' i]"))
        assertTrue(naver.contains("[id^='glad_ad_' i]"))
        assertTrue(naver.contains("[class^='comp_news_ad' i]"))

        // The same markers must not leak onto other sites visited in the built-in browser.
        val otherSite = CosmeticFilterEngine.selectorsForHost(rules, "news.example")
        assertTrue(otherSite.none { it.contains("_tgtLREC") || it.contains("nmap_") || it.contains("gfp_ad_") })
        assertTrue(CosmeticFilterEngine.selectorsForHost(rules, "notnaver.com")
            .none { it.contains("nmap_") })

        // Ordinary Naver page areas keep no hide rule of their own.
        assertTrue(naver.none {
            it.contains("cc_clip_list") || it.contains("MM_home_menu") ||
                it.contains("MM_DO_NOT_AD") || it.contains("view_type_") || it.contains("newsstand")
        })
        val css = CosmeticFilterEngine.cssForHost(rules, "www.naver.com")
        assertTrue(css.contains("[id^='pc-main-ad-' i] { display: none !important; }"))
    }

    @Test fun koreanSlotRulesAreScopedToVendorNamesOnly() {
        val selectors = CosmeticFilterEngine.selectorsForHost(
            CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES),
            "news.example"
        )

        // No rule may key on a bare Korean or English generic word: the wrapper is
        // hidden only when a vendor marker identifies it as an ad slot.
        assertEquals(0, selectors.count { it == ".ad" || it == "[id^='ad']" || it.contains("'ad' i") })
        assertEquals(0, selectors.count { it.startsWith("##") })
        assertTrue(selectors.none { it.contains("class*='ad'") || it.contains("id*='ad'") })
        // Classification is preserved for the pre-existing generic tokens.
        assertTrue(selectors.contains("[class^='ad-banner']"))
        assertTrue(selectors.contains("[class*='-ad-slot']"))
    }

    @Test fun parsesCachedFeedIncrementallyFromReader() {
        val rules = StringReader(
            "! generated filter\n##.generic-ad\nnews.example##.sponsored\n||ads.example^\n"
        ).use { CosmeticFilterEngine.parse(it) }

        assertEquals(setOf(".generic-ad"), rules.genericHide)
        assertEquals(setOf(".generic-ad", ".sponsored"),
            CosmeticFilterEngine.selectorsForHost(rules, "news.example"))
    }

    @Test fun mergesExceptionsAcrossIndependentFilterSources() {
        val base = CosmeticFilterEngine.parse(listOf(
            "##.generic-ad",
            "news.example##.sponsored"
        ))
        val optional = CosmeticFilterEngine.parse(listOf(
            "news.example#@#.generic-ad"
        ))
        val merged = CosmeticFilterEngine.merge(listOf(base, optional))

        assertEquals(setOf(".sponsored"),
            CosmeticFilterEngine.selectorsForHost(merged, "news.example"))
        assertEquals(setOf(".generic-ad"),
            CosmeticFilterEngine.selectorsForHost(merged, "shop.example"))
    }

}
