package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class FilterDnsStatusTextTest {
    @Test fun summaryAddsExcludedRulesAcrossEnabledFilterGroups() {
        assertEquals("DNS 적용 제외 17개", FilterDnsStatusText.summaryExcluded(10, 5, 2))
    }

    @Test fun updateResultUsesDnsSpecificExclusionLabel() {
        assertEquals("DNS 적용 제외 4개", FilterDnsStatusText.updateExcluded(4))
    }

    @Test fun zeroExcludedRulesRemainExplicit() {
        assertEquals("DNS 적용 제외 0개", FilterDnsStatusText.updateExcluded(0))
    }
}
