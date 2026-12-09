package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalFilterSourceSelectionTest {
    private fun query(domain: String): ByteArray = DnsProbe.buildQuery(domain)

    private fun loadRules(securityEnabled: Boolean, androidAdsEnabled: Boolean) {
        val rulesBySource = mutableListOf("block=baseline.example")
        OptionalFilterSourceSelection.enabledSources(securityEnabled, androidAdsEnabled).forEach { source ->
            rulesBySource += when (source) {
                OptionalFilterSource.SECURITY -> "||malware-threat.example^"
                OptionalFilterSource.ANDROID_ADS -> "||a0.app.xiaomi.com^"
            }
        }
        val loaders = rulesBySource.map { rule -> { FilterRuleParser.parse(rule) } }
        DomainFilter.loadParsedRuleSources(
            sources = loaders,
            minimumRuleCounts = loaders.indices.map { if (it == 0) 1 else 0 }
        )
    }

    private fun isBlocked(domain: String): Boolean {
        var upstreamCalls = 0
        val result = DnsQueryPolicy.resolve(query(domain)) {
            upstreamCalls++
            DomainFilter.makeServfail(it)
        }
        assertTrue("DNS query should be parsed for $domain", result != null)
        assertEquals("blocked domains must not reach upstream", if (result!!.blocked) 0 else 1, upstreamCalls)
        assertEquals("only unblocked domains should be forwarded", !result.blocked, result.forwarded)
        return result.blocked
    }

    @Test fun securityToggleAddsThreatIntelligenceRulesWithoutEnablingAppAdsFeed() {
        loadRules(securityEnabled = true, androidAdsEnabled = false)

        assertTrue(isBlocked("cdn.malware-threat.example"))
        assertFalse(isBlocked("sdk.a0.app.xiaomi.com"))
        assertTrue(isBlocked("baseline.example"))
    }

    @Test fun androidAdsToggleAddsSdkRulesWithoutEnablingSecurityFeed() {
        loadRules(securityEnabled = false, androidAdsEnabled = true)

        assertFalse(isBlocked("cdn.malware-threat.example"))
        assertTrue(isBlocked("sdk.mobile-ad-sdk.example"))
        assertTrue(isBlocked("baseline.example"))
    }

    @Test fun disablingBothOptionalFiltersLeavesOnlyTheBundledBaselineRules() {
        loadRules(securityEnabled = false, androidAdsEnabled = false)

        assertFalse(isBlocked("cdn.malware-threat.example"))
        assertFalse(isBlocked("sdk.mobile-ad-sdk.example"))
        assertTrue(isBlocked("baseline.example"))
    }

    @Test fun enablingBothOptionalFiltersAppliesBothIndependentRuleSources() {
        loadRules(securityEnabled = true, androidAdsEnabled = true)

        assertTrue(isBlocked("cdn.malware-threat.example"))
        assertTrue(isBlocked("sdk.mobile-ad-sdk.example"))
        assertTrue(isBlocked("baseline.example"))
    }
}
