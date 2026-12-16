package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DnsRecentEventLogTest {
    @Test fun prependsTimestampedEventsAndKeepsOnlyEightRows() {
        val old = (1..9).joinToString("\n") { "전달 · old$it.example" }
        val result = DnsRecentEventLog.prepend(old, "차단", "ads.example", 1_765_800_000_000L)
        val rows = result.lines()

        assertEquals(DnsRecentEventLog.MAX_ENTRIES, rows.size)
        assertEquals("1765800000000|차단 · ads.example", rows.first())
        assertEquals("전달 · old1.example", rows[1])
        assertEquals("전달 · old7.example", rows.last())
    }

    @Test fun parsesTimestampedAndLegacyRows() {
        val timestamped = DnsRecentEventLog.parseLine("1765800000000|전달 · www.example.com")
        assertEquals(1_765_800_000_000L, timestamped.timestampMillis)
        assertEquals("전달 · www.example.com", timestamped.description)

        val legacy = DnsRecentEventLog.parseLine("차단 · ads.example")
        assertNull(legacy.timestampMillis)
        assertEquals("차단 · ads.example", legacy.description)
    }

    @Test fun displaysLegacyRowsWithoutInventingTimestamps() {
        assertEquals("차단 · ads.example", DnsRecentEventLog.display("차단 · ads.example"))
    }
}
