package com.guardian.adblock

import java.util.Locale

/** Compact, on-device daily DNS counters. Keys use the device-local yyyyMMdd date. */
internal data class PremiumDailyDnsStats(
    val queries: Long = 0,
    val blocked: Long = 0,
    val forwarded: Long = 0,
    val failed: Long = 0,
    val ads: Long = 0,
    val trackers: Long = 0,
    val other: Long = 0,
    val analytics: Long = 0,
    val telemetry: Long = 0,
    val fingerprinting: Long = 0,
    val social: Long = 0
)

internal object PremiumDailyStatsStore {
    const val KEY_PREFIX = "premium_dns_daily_"
    private const val VERSION_V1 = "v1"
    private const val VERSION = "v2"

    fun parse(raw: String?): PremiumDailyDnsStats {
        if (raw.isNullOrBlank()) return PremiumDailyDnsStats()
        val fields = raw.split('|')
        val values = fields.drop(1).map { it.toLongOrNull()?.coerceAtLeast(0L) ?: 0L }
        return when {
            fields.size == 8 && fields[0] == VERSION_V1 ->
                PremiumDailyDnsStats(values[0], values[1], values[2], values[3], values[4], values[5], values[6])
            fields.size == 12 && fields[0] == VERSION ->
                PremiumDailyDnsStats(values[0], values[1], values[2], values[3], values[4], values[5], values[6], values[7], values[8], values[9], values[10])
            else -> PremiumDailyDnsStats()
        }
    }

    fun encode(stats: PremiumDailyDnsStats): String = listOf(
        VERSION, stats.queries, stats.blocked, stats.forwarded, stats.failed,
        stats.ads, stats.trackers, stats.other, stats.analytics, stats.telemetry,
        stats.fingerprinting, stats.social
    ).joinToString("|")

    /** Saturating, non-negative increment shared by lifetime and daily DNS counters. */
    fun incrementCounter(value: Long, shouldIncrement: Boolean): Long {
        val safe = value.coerceAtLeast(0L)
        return if (shouldIncrement && safe < Long.MAX_VALUE) safe + 1L else safe
    }

    private fun increment(value: Long, shouldIncrement: Boolean): Long =
        incrementCounter(value, shouldIncrement)

    fun shouldRetainDateKey(value: String, oldestAllowed: String): Boolean =
        isValidDateKey(value) && isValidDateKey(oldestAllowed) && value >= oldestAllowed

    private fun isValidDateKey(value: String): Boolean {
        if (value.length != 8 || !value.all(Char::isDigit)) return false
        val year = value.substring(0, 4).toIntOrNull() ?: return false
        val month = value.substring(4, 6).toIntOrNull() ?: return false
        val day = value.substring(6, 8).toIntOrNull() ?: return false
        if (year !in 1..9999 || month !in 1..12) return false
        val leap = year % 400 == 0 || (year % 4 == 0 && year % 100 != 0)
        val daysInMonth = when (month) {
            2 -> if (leap) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day in 1..daysInMonth
    }

    fun record(
        current: PremiumDailyDnsStats,
        blocked: Boolean,
        forwarded: Boolean,
        category: String?
    ): PremiumDailyDnsStats {
        val safe = current.copy(
            queries = current.queries.coerceAtLeast(0L),
            blocked = current.blocked.coerceAtLeast(0L),
            forwarded = current.forwarded.coerceAtLeast(0L),
            failed = current.failed.coerceAtLeast(0L),
            ads = current.ads.coerceAtLeast(0L),
            trackers = current.trackers.coerceAtLeast(0L),
            other = current.other.coerceAtLeast(0L),
            analytics = current.analytics.coerceAtLeast(0L),
            telemetry = current.telemetry.coerceAtLeast(0L),
            fingerprinting = current.fingerprinting.coerceAtLeast(0L),
            social = current.social.coerceAtLeast(0L)
        )
        return safe.copy(
            queries = increment(safe.queries, true),
            blocked = increment(safe.blocked, blocked),
            forwarded = increment(safe.forwarded, forwarded),
            failed = increment(safe.failed, !blocked && !forwarded),
            ads = increment(safe.ads, blocked && category == "AD"),
            trackers = increment(safe.trackers, blocked && category == "TRACKER"),
            other = increment(safe.other, blocked && category == "OTHER"),
            analytics = increment(safe.analytics, blocked && category == "ANALYTICS"),
            telemetry = increment(safe.telemetry, blocked && category == "TELEMETRY"),
            fingerprinting = increment(safe.fingerprinting, blocked && category == "FINGERPRINTING"),
            social = increment(safe.social, blocked && category == "SOCIAL")
        )
    }

    /** Formats only the newest available local-day buckets; never includes domains or app identifiers. */
    fun recentTrend(entries: Map<String, PremiumDailyDnsStats>, limit: Int = 7): String {
        if (limit <= 0) return ""
        val valid = entries.entries
            .filter { isValidDateKey(it.key) }
            .sortedByDescending { it.key }
            .take(limit)
        if (valid.isEmpty()) return "일별 통계가 아직 없습니다. DNS 질의가 기록되면 여기에 표시됩니다."
        return valid.joinToString("\n") { (date, stats) ->
            val label = "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6, 8)}"
            String.format(
                Locale.ROOT,
                "%s · 질의 %,d / 차단 %,d / 전달 %,d / 실패 %,d",
                label, stats.queries, stats.blocked, stats.forwarded, stats.failed
            )
        }
    }
}
