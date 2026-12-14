package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class DnsStatsNumberFormatterTest {
    @Test
    fun formatsThousandsWithGroupingSeparators() {
        assertEquals("12,345", DnsStatsNumberFormatter.format(12_345L, Locale.US))
    }

    @Test
    fun formatsZeroWithoutChangingItsValue() {
        assertEquals("0", DnsStatsNumberFormatter.format(0L, Locale.US))
    }

    @Test
    fun clampsNegativeCountersToZero() {
        assertEquals("0", DnsStatsNumberFormatter.format(-42L, Locale.US))
    }

    @Test
    fun formatsLargeLongCountersWithoutOverflow() {
        assertEquals("9,223,372,036,854,775,807", DnsStatsNumberFormatter.format(Long.MAX_VALUE, Locale.US))
    }
}
