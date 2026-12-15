package com.guardian.adblock

/** Shared labels and preference-key rules for per-feed DNS parser exclusions. */
internal object FilterIgnoredReasonSummary {
    fun preferenceKey(
        aggregateKey: String,
        reason: FilterRuleParser.IgnoredReason
    ): String = "$aggregateKey.reason.${reason.name.lowercase(java.util.Locale.ROOT)}"

    fun hasCompleteBuckets(aggregateKey: String, contains: (String) -> Boolean): Boolean =
        FilterRuleParser.IgnoredReason.values().all { contains(preferenceKey(aggregateKey, it)) }

    fun snapshot(
        aggregateKey: String,
        read: (String) -> Int?
    ): Map<FilterRuleParser.IgnoredReason, Int?> =
        FilterRuleParser.IgnoredReason.values().associateWith { reason ->
            read(preferenceKey(aggregateKey, reason))
        }

    fun write(
        aggregateKey: String,
        counts: Map<FilterRuleParser.IgnoredReason, Int>,
        put: (String, Int) -> Unit
    ) {
        FilterRuleParser.IgnoredReason.values().forEach { reason ->
            put(preferenceKey(aggregateKey, reason), counts[reason] ?: 0)
        }
    }

    fun restore(
        aggregateKey: String,
        previous: Map<FilterRuleParser.IgnoredReason, Int?>,
        put: (String, Int) -> Unit,
        remove: (String) -> Unit
    ) {
        previous.forEach { (reason, count) ->
            val key = preferenceKey(aggregateKey, reason)
            if (count == null) remove(key) else put(key, count)
        }
    }

    fun matchesAggregate(counts: Map<FilterRuleParser.IgnoredReason, Int>, aggregate: Int): Boolean =
        aggregate >= 0 && counts.values.all { it >= 0 } && counts.values.sum() == aggregate

    fun format(counts: Map<FilterRuleParser.IgnoredReason, Int>): String {
        val labels = listOf(
            FilterRuleParser.IgnoredReason.COSMETIC to "꾸미기 규칙",
            FilterRuleParser.IgnoredReason.WILDCARD to "와일드카드",
            FilterRuleParser.IgnoredReason.URL_CONSTRAINED to "URL 조건",
            FilterRuleParser.IgnoredReason.CONTEXT_MODIFIER to "추가 조건",
            FilterRuleParser.IgnoredReason.INVALID to "형식 오류"
        )
        return labels.mapNotNull { (reason, label) ->
            counts[reason]?.takeIf { it > 0 }?.let { "$label ${DnsStatsNumberFormatter.format(it.toLong())}" }
        }.ifEmpty { listOf("세부 사유 없음") }.joinToString(" · ")
    }
}
