package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterIgnoredReasonSummaryTest {
    @Test
    fun preferenceKeysAreStableAndReasonSpecific() {
        assertEquals(
            "filter_list_ignored_count.reason.cosmetic",
            FilterIgnoredReasonSummary.preferenceKey(
                FilterListManager.KEY_IGNORED_COUNT,
                FilterRuleParser.IgnoredReason.COSMETIC
            )
        )
        assertEquals(
            "security_filter_ignored_count.reason.url_constrained",
            FilterIgnoredReasonSummary.preferenceKey(
                FilterListManager.KEY_SECURITY_IGNORED_COUNT,
                FilterRuleParser.IgnoredReason.URL_CONSTRAINED
            )
        )
    }

    @Test
    fun legacyAggregateWithoutEveryBucketIsNotReportedAsZeroBreakdown() {
        val present = mutableSetOf(
            "filter_list_ignored_count.reason.cosmetic",
            "filter_list_ignored_count.reason.wildcard"
        )
        assertFalse(
            FilterIgnoredReasonSummary.hasCompleteBuckets("filter_list_ignored_count", present::contains)
        )
        FilterRuleParser.IgnoredReason.values().forEach { reason ->
            present += FilterIgnoredReasonSummary.preferenceKey("filter_list_ignored_count", reason)
        }
        assertTrue(
            FilterIgnoredReasonSummary.hasCompleteBuckets("filter_list_ignored_count", present::contains)
        )
    }

    @Test
    fun aggregateMustMatchTheSumOfReasonBuckets() {
        val counts = mapOf(
            FilterRuleParser.IgnoredReason.COSMETIC to 4,
            FilterRuleParser.IgnoredReason.INVALID to 1
        )
        assertTrue(FilterIgnoredReasonSummary.matchesAggregate(counts, 5))
        assertFalse(FilterIgnoredReasonSummary.matchesAggregate(counts, 6))
    }

    @Test
    fun formatShowsOnlyObservedNonZeroReasons() {
        assertEquals(
            "꾸미기 규칙 3 · URL 조건 2",
            FilterIgnoredReasonSummary.format(
                mapOf(
                    FilterRuleParser.IgnoredReason.COSMETIC to 3,
                    FilterRuleParser.IgnoredReason.URL_CONSTRAINED to 2,
                    FilterRuleParser.IgnoredReason.INVALID to 0
                )
            )
        )
    }
}
