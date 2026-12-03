package com.guardian.adblock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class PremiumDnsThreatEvent(
    val timestampMillis: Long,
    val domain: String,
    val level: PremiumDnsThreatLevel,
    val blocked: Boolean,
    val indicators: List<String>,
    val occurrences: Int = 1
)

/** Stores only local threat signals, never the full DNS query stream. */
internal object PremiumDnsThreatEventStore {
    private const val KEY_EVENTS = "premium_dns_threat_events_v1"
    private const val MAX_EVENTS = 50
    private const val DEDUPE_WINDOW_MS = 5 * 60 * 1000L
    private val lock = Any()

    fun record(context: Context, signal: PremiumDnsThreatSignal) {
        val prefs = context.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        synchronized(lock) {
            val events = read(prefs.getString(KEY_EVENTS, null)).toMutableList()
            val now = System.currentTimeMillis()
            val existingIndex = events.indexOfFirst {
                it.domain == signal.domain &&
                    it.level == signal.level &&
                    it.blocked == signal.blocked &&
                    now - it.timestampMillis in 0..DEDUPE_WINDOW_MS
            }
            if (existingIndex >= 0) {
                val existing = events[existingIndex]
                events[existingIndex] = existing.copy(
                    timestampMillis = now,
                    indicators = (existing.indicators + signal.indicators).distinct().take(8),
                    occurrences = (existing.occurrences + 1).coerceAtMost(Int.MAX_VALUE)
                )
            } else {
                events.add(
                    0,
                    PremiumDnsThreatEvent(
                        timestampMillis = now,
                        domain = signal.domain,
                        level = signal.level,
                        blocked = signal.blocked,
                        indicators = signal.indicators.distinct().take(8)
                    )
                )
            }
            val encoded = JSONArray()
            events.sortedByDescending { it.timestampMillis }.take(MAX_EVENTS).forEach { event ->
                encoded.put(
                    JSONObject()
                        .put("at", event.timestampMillis)
                        .put("domain", event.domain)
                        .put("level", event.level.name)
                        .put("blocked", event.blocked)
                        .put("occurrences", event.occurrences)
                        .put("indicators", JSONArray(event.indicators))
                )
            }
            prefs.edit().putString(KEY_EVENTS, encoded.toString()).apply()
        }
    }

    fun recent(context: Context, limit: Int = 5): List<PremiumDnsThreatEvent> {
        if (limit <= 0) return emptyList()
        val prefs = context.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        return synchronized(lock) {
            read(prefs.getString(KEY_EVENTS, null))
                .sortedByDescending { it.timestampMillis }
                .take(limit)
        }
    }

    fun total(context: Context): Int {
        val prefs = context.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        return synchronized(lock) { read(prefs.getString(KEY_EVENTS, null)).size }
    }

    private fun read(raw: String?): List<PremiumDnsThreatEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val level = runCatching {
                        PremiumDnsThreatLevel.valueOf(item.optString("level"))
                    }.getOrNull() ?: continue
                    val domain = item.optString("domain").takeIf(String::isNotBlank) ?: continue
                    val indicatorsJson = item.optJSONArray("indicators") ?: JSONArray()
                    val indicators = buildList {
                        for (indicatorIndex in 0 until indicatorsJson.length()) {
                            indicatorsJson.optString(indicatorIndex)
                                .takeIf(String::isNotBlank)?.let(::add)
                        }
                    }
                    add(
                        PremiumDnsThreatEvent(
                            timestampMillis = item.optLong("at").coerceAtLeast(0L),
                            domain = domain,
                            level = level,
                            blocked = item.optBoolean("blocked", false),
                            indicators = indicators,
                            occurrences = item.optInt("occurrences", 1).coerceAtLeast(1)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
