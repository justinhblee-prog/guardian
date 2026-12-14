package com.guardian.adblock

import java.util.Locale

/**
 * Formats live DNS counters consistently with locale-aware thousands separators.
 */
object DnsStatsNumberFormatter {
    fun format(value: Long, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%,d", value.coerceAtLeast(0L))
}
