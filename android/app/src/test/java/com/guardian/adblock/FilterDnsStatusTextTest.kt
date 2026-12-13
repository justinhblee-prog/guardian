package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class FilterDnsStatusTextTest {
    @Test fun summaryAddsExcludedRulesAcrossEnabledFilterGroupsAndGuardianBase() {
        assertEquals("DNS 적용 제외 20개", FilterDnsStatusText.summaryExcluded(10, 5, 2, 3))
    }

    @Test fun updateResultUsesDnsSpecificExclusionLabel() {
        assertEquals("DNS 적용 제외 4개", FilterDnsStatusText.updateExcluded(4))
    }

    @Test fun zeroExcludedRulesRemainExplicit() {
        assertEquals("DNS 적용 제외 0개", FilterDnsStatusText.updateExcluded(0))
    }
}
