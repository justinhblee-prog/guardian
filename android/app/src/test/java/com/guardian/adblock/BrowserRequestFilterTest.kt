package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guardian's own WebView must drop ad and tracker requests itself: the VPN tunnel is
 * optional and DNS-only, so a page could still fetch ad frames over HTTPS.
 */
class BrowserRequestFilterTest {
    private fun sharedRules(): FilterRuleParser.Parsed = FilterRuleParser.parse(
        listOf(
            "block=doubleclick.net",
            "block=adfit.kakao.com",
            "block=dable.io",
            "block=adcr.naver.com",
            "allow=allowed.example"
        )
    )

    @Test fun bundledBaselineBlocksKoreanAdHostsAndTheirSubdomains() {
        val filter = BrowserRequestFilter.fromParsed(sharedRules())

        assertTrue(filter.blocksHost("adfit.kakao.com"))
        assertTrue(filter.blocksHost("dable.io"))
        assertTrue(filter.blocksHost("api.dable.io"))
        assertTrue(filter.blocksHost("adcr.naver.com"))
        assertTrue(filter.blocksHost("ads.doubleclick.net"))
        assertFalse(filter.blocksHost("example.com"))
        assertFalse(filter.blocksHost("allowed.example"))
    }

    @Test fun bundledBaselineBlocksNaverFirstPartyAdHostsButNotNaverContent() {
        val filter = BrowserRequestFilter.fromParsed(
            FilterRuleParser.parse(
                listOf(
                    "block=veta.naver.com",
                    "block=tivan.naver.com",
                    "block=ader.naver.com",
                    "block=recoshopping.naver.com"
                )
            )
        )

        // Display-ad serving, SSP tracking, click redirection and the right-rail
        // shopping ad frame are all ad-only hosts.
        assertTrue(filter.blocksHost("siape.veta.naver.com"))
        assertTrue(filter.blocksHost("nam.veta.naver.com"))
        assertTrue(filter.blocksHost("tivan.naver.com"))
        assertTrue(filter.blocksHost("ader.naver.com"))
        assertTrue(filter.blocksHost("recoshopping.naver.com"))
        // Naver itself, its sign-in and its content CDNs must keep working.
        assertFalse(filter.blocksHost("m.naver.com"))
        assertFalse(filter.blocksHost("www.naver.com"))
        assertFalse(filter.blocksHost("nid.naver.com"))
        assertFalse(filter.blocksHost("s.pstatic.net"))
        assertFalse(filter.blocksHost("pstatic.net"))
    }

    @Test fun hostMatchingIsCaseInsensitiveAndIgnoresTheRootLabel() {
        val filter = BrowserRequestFilter.fromParsed(sharedRules())

        assertTrue(filter.blocksHost("API.DABLE.IO"))
        assertTrue(filter.blocksHost("api.dable.io."))
        assertFalse(filter.blocksHost(null))
        assertFalse(filter.blocksHost(""))
        assertFalse(filter.blocksHost("   "))
        // A longer label that merely ends with the rule text is a different host.
        assertFalse(filter.blocksHost("notdable.io"))
    }

    @Test fun userAllowEntryWinsOverBundledAndUserBlocks() {
        val filter = BrowserRequestFilter.fromParsed(
            sharedRules(),
            userBlock = listOf("tracker.example"),
            userAllow = listOf("dable.io")
        )

        assertFalse(filter.blocksHost("api.dable.io"))
        assertTrue(filter.blocksHost("sub.tracker.example"))
        assertEquals(4, filter.bundledRuleCount)
        assertEquals(2, filter.userRuleCount)
    }

    @Test fun downloadedFeedRulesApplyWithoutBeingParsedAgain() {
        // The VPN service keeps the active rule set; the browser consults it so the
        // community feeds stay effective without a second copy in memory.
        DomainFilter.loadRules(listOf("block=feed-only.example", "allow=allowed.feed-only.example"))

        val filter = BrowserRequestFilter.fromParsed(sharedRules())
        assertTrue(filter.blocksHost("cdn.feed-only.example"))
        assertFalse(filter.blocksHost("allowed.feed-only.example"))
    }

    @Test fun explicitNavigationIsNeverAnsweredWithABlockedResponse() {
        val filter = BrowserRequestFilter.fromParsed(sharedRules())

        assertFalse(filter.shouldBlockRequest(isForMainFrame = true, scheme = "https", hostname = "dable.io"))
        assertTrue(filter.shouldBlockRequest(isForMainFrame = false, scheme = "https", hostname = "dable.io"))
        assertTrue(filter.shouldBlockRequest(isForMainFrame = false, scheme = "http", hostname = "dable.io"))
        assertFalse(filter.shouldBlockRequest(isForMainFrame = false, scheme = "data", hostname = "dable.io"))
        assertFalse(filter.shouldBlockRequest(isForMainFrame = false, scheme = "https", hostname = "example.com"))
    }

    @Test fun unreadableAssetFallsBackToTheShippedBootstrapRules() {
        val filter = BrowserRequestFilter.fromParsed(null)

        assertTrue(filter.blocksHost("ads.doubleclick.net"))
        assertTrue(filter.blocksHost("adfit.kakao.com"))
        assertTrue(filter.blocksHost("api.dable.io"))
        assertTrue(filter.blocksHost("tg.widerplanet.com"))
        assertEquals(DomainFilter.bootstrapRuleLines().size, filter.bundledRuleCount)
    }

    @Test fun emptyUserRulesAreIgnored() {
        val filter = BrowserRequestFilter.fromParsed(
            sharedRules(),
            userBlock = listOf("", "   ", ".", "user.example"),
            userAllow = listOf("")
        )

        assertEquals(1, filter.userRuleCount)
        assertTrue(filter.blocksHost("user.example"))
    }
}
