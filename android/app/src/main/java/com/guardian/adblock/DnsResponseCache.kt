package com.guardian.adblock

/**
 * TTL-aware in-memory cache for DNS responses answered through the local VPN resolver.
 *
 * Entries are keyed by the canonical question (qname + qtype + qclass) and kept in an
 * access-ordered map so the least recently used entry is evicted once [maxEntries] is
 * reached. A cache hit returns a fresh copy whose 2-byte Transaction ID matches the
 * calling query and whose record TTLs are decremented by the time spent in the cache.
 *
 * Only successful answers (NOERROR with at least one answer record) and negative
 * NXDOMAIN answers that carry an authority TTL are stored. SERVFAIL, REFUSED, other
 * error responses, truncated responses and locally blocked domains are never cached.
 */
class DnsResponseCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxTtlSeconds: Long = DEFAULT_MAX_TTL_SECONDS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private data class Key(val name: String, val type: Int, val qclass: Int)

    private data class TtlField(val offset: Int, val ttlSeconds: Long)

    private data class ParsedTtl(val offset: Int, val ttlSeconds: Long, val section: Int)

    private class Entry(
        val data: ByteArray,
        val storedAtMs: Long,
        val expiresAtMs: Long,
        val ttlFields: Array<TtlField>
    )

    // accessOrder = true makes the eldest entry the least recently used one.
    private val entries = LinkedHashMap<Key, Entry>(16, 0.75f, true)

    /** Returns a cached response for [query] with its Transaction ID rewritten, or null. */
    @Synchronized
    fun get(query: ByteArray): ByteArray? {
        val key = keyFor(query) ?: return null
        val entry = entries[key] ?: return null
        val now = clock()
        if (now >= entry.expiresAtMs) {
            entries.remove(key)
            return null
        }
        val response = entry.data.copyOf()
        // The cached answer belongs to an earlier transaction; every hit must carry
        // the current query's own 2-byte Transaction ID.
        response[0] = query[0]
        response[1] = query[1]
        val elapsedSeconds = (now - entry.storedAtMs).coerceAtLeast(0L) / 1000L
        if (elapsedSeconds > 0L) {
            for (field in entry.ttlFields) {
                val remaining = (field.ttlSeconds - elapsedSeconds).coerceAtLeast(0L)
                writeU32(response, field.offset, remaining)
            }
        }
        return response
    }

    /** Stores [response] for [query] when it is a cacheable, TTL-bearing answer. */
    @Synchronized
    fun put(query: ByteArray, response: ByteArray) {
        if (maxEntries <= 0) return
        val key = keyFor(query) ?: return
        if (!DomainFilter.isMatchingResponse(query, response)) return
        val rcode = response[3].toInt() and 0x0f
        val answerCount = u16(response, 6)
        val authorityCount = u16(response, 8)
        val relevantSection = when {
            rcode == 0 && answerCount > 0 -> SECTION_ANSWER
            rcode == 3 && authorityCount > 0 -> SECTION_AUTHORITY
            else -> return
        }
        val parsed = parseTtlFields(response) ?: return
        val ttlSeconds = parsed
            .filter { it.section == relevantSection }
            .minOfOrNull { it.ttlSeconds } ?: return
        val effectiveTtl = minOf(ttlSeconds, maxTtlSeconds)
        if (effectiveTtl <= 0L) return
        val now = clock()
        entries[key] = Entry(
            data = response.copyOf(),
            storedAtMs = now,
            expiresAtMs = now + effectiveTtl * 1000L,
            ttlFields = parsed.map { TtlField(it.offset, it.ttlSeconds) }.toTypedArray()
        )
        trimToCapacity()
    }

    /** Drops every entry; called when block rules are reloaded or a new tunnel starts. */
    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    private fun trimToCapacity() {
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun keyFor(query: ByteArray): Key? {
        if (query.size < 17) return null
        val name = DomainFilter.readQuestionName(query) ?: return null
        val questionEnd = skipName(query, 12) ?: return null
        if (questionEnd + 4 > query.size) return null
        return Key(name, u16(query, questionEnd), u16(query, questionEnd + 2))
    }

    /**
     * Collects (offset, TTL) for every resource record except OPT pseudo-records,
     * whose TTL field carries extended flags instead of a lifetime.
     */
    private fun parseTtlFields(message: ByteArray): List<ParsedTtl>? {
        if (message.size < 12) return null
        if (u16(message, 4) != 1) return null
        val sectionCounts = intArrayOf(u16(message, 6), u16(message, 8), u16(message, 10))
        var p = skipName(message, 12) ?: return null
        if (p + 4 > message.size) return null
        p += 4 // QTYPE + QCLASS of the single question
        val fields = ArrayList<ParsedTtl>()
        for (section in 0..2) {
            repeat(sectionCounts[section]) {
                p = skipName(message, p) ?: return null
                if (p + 10 > message.size) return null
                val type = u16(message, p)
                val ttl = u32(message, p + 4)
                val rdataLength = u16(message, p + 8)
                val next = p + 10 + rdataLength
                if (next > message.size) return null
                if (type != TYPE_OPT) fields.add(ParsedTtl(p + 4, ttl, section))
                p = next
            }
        }
        return fields
    }

    /** Skips a (possibly compressed) DNS name and returns the offset right after it. */
    private fun skipName(message: ByteArray, start: Int): Int? {
        var p = start
        var labels = 0
        while (p < message.size) {
            val length = message[p].toInt() and 0xff
            if (length == 0) return p + 1
            if ((length and 0xc0) == 0xc0) {
                return if (p + 1 < message.size) p + 2 else null
            }
            if ((length and 0xc0) != 0 || length > 63) return null
            p += 1 + length
            if (++labels > 128) return null
        }
        return null
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)

    private fun writeU32(bytes: ByteArray, offset: Int, value: Long) {
        val bounded = value.coerceIn(0L, 0xffffffffL)
        bytes[offset] = (bounded ushr 24).toByte()
        bytes[offset + 1] = (bounded ushr 16).toByte()
        bytes[offset + 2] = (bounded ushr 8).toByte()
        bytes[offset + 3] = bounded.toByte()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 512
        const val DEFAULT_MAX_TTL_SECONDS = 300L
        private const val SECTION_ANSWER = 0
        private const val SECTION_AUTHORITY = 1
        private const val TYPE_OPT = 41
    }
}
