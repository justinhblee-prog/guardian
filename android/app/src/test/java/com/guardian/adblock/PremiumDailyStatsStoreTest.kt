package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDailyStatsStoreTest {
    @Test fun encodesAndParsesCountersWithoutLosingValues() {
        val expected = PremiumDailyDnsStats(100, 20, 75, 5, 10, 6, 4)
        assertEquals(expected, PremiumDailyStatsStore.parse(PremiumDailyStatsStore.encode(expected)))
    }

    @Test fun malformedAndNegativeStoredValuesAreHandledSafely() {
        assertEquals(PremiumDailyDnsStats(), PremiumDailyStatsStore.parse("broken"))
        assertEquals(PremiumDailyDnsStats(0, 2, 0, 0, 0, 0, 0),
            PremiumDailyStatsStore.parse("v1|-1|2|oops|0|-5|0|0"))
    }

    @Test fun recordsOutcomeAndBlockedCategoryCounters() {
        val first = PremiumDailyStatsStore.record(PremiumDailyDnsStats(), true, false, "AD")
        val second = PremiumDailyStatsStore.record(first, false, true, null)
        val third = PremiumDailyStatsStore.record(second, false, false, null)
        assertEquals(PremiumDailyDnsStats(3, 1, 1, 1, 1, 0, 0), third)
    }

    @Test fun categoryCountersOnlyIncreaseForBlockedQueries() {
        val result = PremiumDailyStatsStore.record(PremiumDailyDnsStats(), false, true, "AD")
        assertEquals(0L, result.ads)
        val other = PremiumDailyStatsStore.record(PremiumDailyDnsStats(), true, false, "OTHER")
        assertEquals(1L, other.other)
    }

    @Test fun recentTrendSortsDatesAndLimitsRows() {
        val data = mapOf(
            "20261126" to PremiumDailyDnsStats(10, 2, 8, 0),
            "20261128" to PremiumDailyDnsStats(30, 5, 24, 1),
            "20261127" to PremiumDailyDnsStats(20, 3, 17, 0)
        )
        val trend = PremiumDailyStatsStore.recentTrend(data, 2)
        assertTrue(trend.startsWith("2026-11-28"))
        assertTrue(trend.contains("2026-11-27"))
        assertTrue(!trend.contains("2026-11-26"))
    }

    @Test fun emptyTrendHasAnExplicitNoDataMessage() {
        assertTrue(PremiumDailyStatsStore.recentTrend(emptyMap()).contains("아직 없습니다"))
    }
}
