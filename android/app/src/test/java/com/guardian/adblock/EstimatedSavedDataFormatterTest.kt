package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class EstimatedSavedDataFormatterTest {
    @Test
    fun showsZeroForNoBlockedQueries() {
        assertEquals("약 0 KB", EstimatedSavedDataFormatter.label(0L, Locale.US))
    }

    @Test
    fun usesDocumentedTwentyFourKibibyteAssumption() {
        assertEquals("약 24 KB", EstimatedSavedDataFormatter.label(1L, Locale.US))
    }

    @Test
    fun switchesToMegabytesAtOneMebibyte() {
        assertEquals("약 1.01 MB", EstimatedSavedDataFormatter.label(43L, Locale.US))
    }

    @Test
    fun groupsLargeEstimatedValues() {
        assertEquals("약 23,437.50 MB", EstimatedSavedDataFormatter.label(1_000_000L, Locale.US))
    }

    @Test
    fun clampsNegativeCountersToZero() {
        assertEquals("약 0 KB", EstimatedSavedDataFormatter.label(-1L, Locale.US))
    }
}
