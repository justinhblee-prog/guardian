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
        assertFalse(FilterIgnoredReasonSummary.matchesAggregate(counts, -1))
        assertFalse(
            FilterIgnoredReasonSummary.matchesAggregate(
                counts + (FilterRuleParser.IgnoredReason.WILDCARD to -1),
                4
            )
        )
    }

    @Test
    fun snapshotAndRestorePreserveOldValuesAndRemovePreviouslyMissingBuckets() {
        val values = mutableMapOf(
            "filter_list_ignored_count.reason.cosmetic" to 7,
            "filter_list_ignored_count.reason.wildcard" to 2
        )
        val before = FilterIgnoredReasonSummary.snapshot("filter_list_ignored_count") { values[it] }

        FilterIgnoredReasonSummary.write(
            "filter_list_ignored_count",
            mapOf(FilterRuleParser.IgnoredReason.INVALID to 5)
        ) { key, value -> values[key] = value }

        assertEquals(5, values["filter_list_ignored_count.reason.invalid"])
        assertEquals(0, values["filter_list_ignored_count.reason.cosmetic"])

        FilterIgnoredReasonSummary.restore(
            "filter_list_ignored_count",
            before,
            put = { key, value -> values[key] = value },
            remove = { key -> values.remove(key) }
        )

        assertEquals(7, values["filter_list_ignored_count.reason.cosmetic"])
        assertEquals(2, values["filter_list_ignored_count.reason.wildcard"])
        assertFalse(values.containsKey("filter_list_ignored_count.reason.invalid"))
    }

    @Test
    fun formatGroupsLargeReasonCounts() {
        assertEquals(
            "꾸미기 규칙 12,345 · URL 조건 2,000",
            FilterIgnoredReasonSummary.format(
                mapOf(
                    FilterRuleParser.IgnoredReason.COSMETIC to 12_345,
                    FilterRuleParser.IgnoredReason.URL_CONSTRAINED to 2_000
                )
            )
        )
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
