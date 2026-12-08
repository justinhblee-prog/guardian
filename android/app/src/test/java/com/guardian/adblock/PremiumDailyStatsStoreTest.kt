package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDailyStatsStoreTest {
    @Test fun encodesAndParsesCountersWithoutLosingValues() {
        val expected = PremiumDailyDnsStats(100, 20, 75, 5, 10, 6, 4, 3, 2, 1, 7)
        assertEquals(expected, PremiumDailyStatsStore.parse(PremiumDailyStatsStore.encode(expected)))
    }

    @Test fun migratesLegacyDailyCountersWithoutDiscardingExistingValues() {
        assertEquals(
            PremiumDailyDnsStats(100, 20, 75, 5, 10, 6, 4),
            PremiumDailyStatsStore.parse("v1|100|20|75|5|10|6|4")
        )
    }

    @Test fun recordsAllExpandedCategoriesOnlyForBlockedQueries() {
        var stats = PremiumDailyDnsStats()
        for (category in listOf("ANALYTICS", "TELEMETRY", "FINGERPRINTING", "SOCIAL")) {
            stats = PremiumDailyStatsStore.record(stats, true, false, category)
        }
        val forwarded = PremiumDailyStatsStore.record(stats, false, true, "SOCIAL")
        assertEquals(1L, forwarded.analytics)
        assertEquals(1L, forwarded.telemetry)
        assertEquals(1L, forwarded.fingerprinting)
        assertEquals(1L, forwarded.social)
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

    @Test fun countersSaturateInsteadOfOverflowing() {
        val max = Long.MAX_VALUE
        val current = PremiumDailyDnsStats(max, max, max, max, max, max, max, max, max, max, max)
        assertEquals(current, PremiumDailyStatsStore.record(current, true, false, "AD"))
    }

    @Test fun lifetimeCounterIncrementIsNonNegativeAndSaturating() {
        assertEquals(1L, PremiumDailyStatsStore.incrementCounter(-9L, true))
        assertEquals(0L, PremiumDailyStatsStore.incrementCounter(-9L, false))
        assertEquals(Long.MAX_VALUE, PremiumDailyStatsStore.incrementCounter(Long.MAX_VALUE, true))
        assertEquals(41L, PremiumDailyStatsStore.incrementCounter(41L, false))
    }

    @Test fun recentTrendRejectsImpossibleCalendarDates() {
        val data = mapOf(
            "20261128" to PremiumDailyDnsStats(1, 1, 0, 0),
            "20260230" to PremiumDailyDnsStats(999, 999, 0, 0),
            "20261301" to PremiumDailyDnsStats(999, 999, 0, 0),
            "20240229" to PremiumDailyDnsStats(2, 1, 1, 0),
            "00000000" to PremiumDailyDnsStats(999, 999, 0, 0)
        )
        val trend = PremiumDailyStatsStore.recentTrend(data)
        assertTrue(trend.contains("2026-11-28"))
        assertTrue(trend.contains("2024-02-29"))
        assertTrue(!trend.contains("2026-02-30"))
        assertTrue(!trend.contains("2026-13-01"))
        assertTrue(!trend.contains("0000-00-00"))
    }

    @Test fun dailyBucketRetentionRejectsMalformedAndExpiredDateKeys() {
        assertTrue(PremiumDailyStatsStore.shouldRetainDateKey("20261129", "20261030"))
        assertTrue(!PremiumDailyStatsStore.shouldRetainDateKey("20261029", "20261030"))
        assertTrue(!PremiumDailyStatsStore.shouldRetainDateKey("20260230", "20261030"))
        assertTrue(!PremiumDailyStatsStore.shouldRetainDateKey("99999999", "20261030"))
        assertTrue(!PremiumDailyStatsStore.shouldRetainDateKey("20261129", "20260230"))
    }

    @Test fun emptyTrendHasAnExplicitNoDataMessage() {
        assertTrue(PremiumDailyStatsStore.recentTrend(emptyMap()).contains("아직 없습니다"))
    }
}
