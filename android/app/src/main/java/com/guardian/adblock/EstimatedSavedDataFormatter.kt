package com.guardian.adblock

import java.util.Locale

/**
 * Heuristic only: DNS blocking does not reveal the HTTP payload a browser
 * would otherwise have downloaded. The UI therefore labels this value as an
 * estimate and discloses the 24 KiB-per-blocked-query assumption.
 */
internal object EstimatedSavedDataFormatter {
    private const val ESTIMATED_BYTES_PER_BLOCKED_QUERY = 24.0 * 1024.0

    fun label(blockedQueries: Long, locale: Locale = Locale.getDefault()): String {
        val bytes = blockedQueries.coerceAtLeast(0L).toDouble() * ESTIMATED_BYTES_PER_BLOCKED_QUERY
        return if (bytes >= 1024.0 * 1024.0) {
            String.format(locale, "약 %,.2f MB", bytes / (1024.0 * 1024.0))
        } else {
            String.format(locale, "약 %,.0f KB", bytes / 1024.0)
        }
    }
}
