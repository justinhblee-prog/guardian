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

    private fun successfulAResponse(request: ByteArray): ByteArray {
        val response = request.copyOf(request.size + 16)
        response[2] = 0x81.toByte()
        response[3] = 0x80.toByte()
        response[6] = 0
        response[7] = 1
        response[8] = 0
        response[9] = 0
        response[10] = 0
        response[11] = 0
        val answer = byteArrayOf(
            0xc0.toByte(), 0x0c,
            0x00, 0x01,
            0x00, 0x01,
            0x00, 0x00, 0x00, 0x3c,
            0x00, 0x04,
            0x5d, 0xb8.toByte(), 0xd8.toByte(), 0x22
        )
        return response.copyOf(request.size + answer.size).also {
            answer.copyInto(it, request.size)
        }
    }

    private fun isBlocked(domain: String): Boolean {
        var upstreamCalls = 0
        val result = DnsQueryPolicy.resolve(query(domain)) {
            upstreamCalls++
            successfulAResponse(it)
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
        assertTrue(isBlocked("sdk.a0.app.xiaomi.com"))
        assertTrue(isBlocked("baseline.example"))
    }

    @Test fun disablingBothOptionalFiltersLeavesOnlyTheBundledBaselineRules() {
        loadRules(securityEnabled = false, androidAdsEnabled = false)

        assertFalse(isBlocked("cdn.malware-threat.example"))
        assertFalse(isBlocked("sdk.a0.app.xiaomi.com"))
        assertTrue(isBlocked("baseline.example"))
    }

    @Test fun enablingBothOptionalFiltersAppliesBothIndependentRuleSources() {
        loadRules(securityEnabled = true, androidAdsEnabled = true)

        assertTrue(isBlocked("cdn.malware-threat.example"))
        assertTrue(isBlocked("sdk.a0.app.xiaomi.com"))
        assertTrue(isBlocked("baseline.example"))
    }
}
