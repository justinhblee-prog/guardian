package com.guardian.adblock

object DomainFilter {
    // Bootstrap defaults are replaced only after a valid shared rule asset is loaded.
    private val bootstrapBlocked = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adnxs.com", "adform.net", "taboola.com", "outbrain.com",
        "criteo.com", "scorecardresearch.com", "quantserve.com",
        "ad00.inews24.com", "adfit.kakao.com", "ad.daum.net", "dable.io",
        "mobon.net", "realclick.co.kr", "widerplanet.com", "exelbid.com",
        "adop.cc", "adcr.naver.com", "searchad-phinf.pstatic.net", "acecounter.com",
        // Naver's own ad-serving hosts. Never the portal or its content CDNs.
        "veta.naver.com", "tivan.naver.com", "ader.naver.com", "recoshopping.naver.com"
    )
    private data class RuleSet(val blocked: Set<String>, val allowed: Set<String>, val importantBlocked: Set<String>)
    @Volatile private var activeRules = RuleSet(bootstrapBlocked, emptySet(), emptySet())

    /** Loads list-backed sources for callers that already hold a small collection. */
    fun loadRuleSources(
        sources: List<() -> List<String>>,
        minimumRuleCounts: List<Int>,
        userBlockDomains: List<String> = emptyList(),
        userAllowDomains: List<String> = emptyList()
    ) {
        loadParsedRuleSources(
            sources.map { load -> { FilterRuleParser.parse(load()) } },
            minimumRuleCounts,
            userBlockDomains,
            userAllowDomains
        )
    }

    /** Merges reader-parsed sources so large disk feeds never become line-sized String lists. */
    fun loadParsedRuleSources(
        sources: List<() -> FilterRuleParser.Parsed>,
        minimumRuleCounts: List<Int>,
        userBlockDomains: List<String> = emptyList(),
        userAllowDomains: List<String> = emptyList()
    ) {
        require(sources.isNotEmpty() && sources.size == minimumRuleCounts.size) {
            "Filter source validation configuration is incomplete"
        }
        val blocked = HashSet<String>()
        val allowed = HashSet<String>()
        val importantBlocked = HashSet<String>()
        sources.forEachIndexed { index, load ->
            val parsed = load()
            val count = parsed.blocked.size + parsed.importantBlocked.size
            require(count >= minimumRuleCounts[index]) {
                "Filter source ${index + 1} has too few valid DNS rules: $count"
            }
            blocked.addAll(parsed.blocked)
            allowed.addAll(parsed.allowed)
            importantBlocked.addAll(parsed.importantBlocked)
        }
        userBlockDomains.forEach { DomainFilter.normalizeRuleDomain(it)?.let(blocked::add) }
        userAllowDomains.forEach { DomainFilter.normalizeRuleDomain(it)?.let(allowed::add) }
        require(blocked.isNotEmpty() || importantBlocked.isNotEmpty()) {
            "Filter sources contain no valid DNS block rules"
        }
        // One volatile swap keeps allow/block precedence consistent during live updates.
        activeRules = RuleSet(blocked, allowed, importantBlocked)
    }

    /** Loads the canonical cross-platform rules shipped as an Android asset. */
    fun loadRules(lines: List<String>) {
        loadRuleSources(listOf({ lines }), listOf(1))
    }

    enum class BlockCategory { AD, TRACKER, ANALYTICS, TELEMETRY, FINGERPRINTING, SOCIAL, OTHER }
    enum class OtherBlockSubcategory { MALWARE_PHISHING, CRYPTOMINING, TELEMETRY, OTHER }

    /**
     * Reporting-only heuristic for domains already classified as OTHER.
     * It never changes the block/allow decision.
     */
    fun classifyOtherBlockedDomain(domain: String): OtherBlockSubcategory {
        val value = domain.lowercase(java.util.Locale.ROOT)
        return when {
            listOf(
                "phishing", "malware", "virus", "trojan", "ransom", "botnet",
                "exploit", "scam", "fraud", "malvertis", "badware"
            ).any(value::contains) -> OtherBlockSubcategory.MALWARE_PHISHING
            listOf(
                "coinhive", "cryptonight", "cryptominer", "crypto-miner",
                "webmine", "coin-hive", "minero", "coinimp"
            ).any(value::contains) -> OtherBlockSubcategory.CRYPTOMINING
            listOf(
                "telemetry", "crashlytics", "sentry", "bugsnag", "appcenter",
                "datadog", "newrelic", "rollbar", "raygun"
            ).any(value::contains) -> OtherBlockSubcategory.TELEMETRY
            else -> OtherBlockSubcategory.OTHER
        }
    }

    /**
     * Best-effort reporting category only. Imported DNS lists do not carry
     * consistent taxonomy; these labels never affect the blocking decision.
     */
    fun classifyBlockedDomain(domain: String): BlockCategory {
        val value = domain.lowercase(java.util.Locale.ROOT)
        val adMarkers = listOf(
            "doubleclick", "googlesyndication", "googleadservices", "adservice",
            "adsystem", "adserver", "adnxs", "adform", "taboola", "outbrain",
            "criteo", "popads", "adroll", "advert", "pubmatic"
        )
        val fingerprintMarkers = listOf(
            "fingerprint", "fpjs", "device-fingerprint", "canvas-fingerprint",
            "webgl-fingerprint", "browserleaks"
        )
        val socialMarkers = listOf(
            "connect.facebook", "facebook", "fbcdn", "instagram", "twitter",
            "tiktok", "pinterest", "linkedin", "snapchat", "reddit"
        )
        val telemetryMarkers = listOf(
            "telemetry", "crashlytics", "appcenter", "sentry", "bugsnag",
            "datadog-rum", "newrelic"
        )
        val analyticsMarkers = listOf(
            "analytics", "metrics", "scorecardresearch", "quantserve", "mixpanel",
            "segment.", "amplitude", "hotjar", "matomo", "clarity.ms"
        )
        val trackerMarkers = listOf("tracking", "track.", "pixel.")
        return when {
            adMarkers.any(value::contains) -> BlockCategory.AD
            fingerprintMarkers.any(value::contains) -> BlockCategory.FINGERPRINTING
            socialMarkers.any(value::contains) -> BlockCategory.SOCIAL
            telemetryMarkers.any(value::contains) -> BlockCategory.TELEMETRY
            analyticsMarkers.any(value::contains) -> BlockCategory.ANALYTICS
            trackerMarkers.any(value::contains) -> BlockCategory.TRACKER
            else -> BlockCategory.OTHER
        }
    }

    fun blockedRuleCount(): Int = activeRules.blocked.size + activeRules.importantBlocked.size
    fun allowedRuleCount(): Int = activeRules.allowed.size

    /** The always-shipped bootstrap domains, in shared-rule syntax. */
    fun bootstrapRuleLines(): List<String> = bootstrapBlocked.map { "block=$it" }

    /** Normalize a user-entered hostname. Only ASCII DNS labels are accepted. */
    fun normalizeRuleDomain(raw: String): String? {
        val domain = raw.trim().trimEnd('.').lowercase(java.util.Locale.ROOT)
        if (domain.length !in 1..253) return null
        val labels = domain.split('.')
        val valid = labels.all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                (label.first() in 'a'..'z' || label.first() in '0'..'9') &&
                (label.last() in 'a'..'z' || label.last() in '0'..'9') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }
        return if (valid) domain else null
    }

    private fun isValidRuleDomain(domain: String): Boolean = normalizeRuleDomain(domain) == domain

    fun isBlocked(domain: String): Boolean {
        val d = domain.trim().trimEnd('.').lowercase(java.util.Locale.ROOT)
        if (d.isEmpty() || d.length > 253) return false
        val snapshot = activeRules
        // Hash lookups by DNS label avoid scanning every downloaded rule for
        // every query. Work is bounded by the number of labels in the domain.
        if (matchesDomainOrParent(d, snapshot.importantBlocked)) return true
        if (matchesDomainOrParent(d, snapshot.allowed)) return false
        return matchesDomainOrParent(d, snapshot.blocked)
    }

    /**
     * Reports whether an allow rule (user or feed) covers this host.
     *
     * Guardian's WebView blocker adds its own bundled rules on top of the active
     * VPN rule set, so it must know when an explicit allow must win over those.
     */
    fun isAllowed(domain: String): Boolean {
        val d = domain.trim().trimEnd('.').lowercase(java.util.Locale.ROOT)
        if (d.isEmpty() || d.length > 253) return false
        return matchesDomainOrParent(d, activeRules.allowed)
    }

    private fun matchesDomainOrParent(domain: String, rules: Set<String>): Boolean {
        var candidate = domain
        while (true) {
            if (candidate in rules) return true
            val separator = candidate.indexOf('.')
            if (separator < 0) return false
            candidate = candidate.substring(separator + 1)
        }
    }

    /**
     * Accept only a standard, single-question DNS query. Compression pointers are
     * deliberately rejected in QNAME because a query's first question is uncompressed.
     */
    private fun questionEnd(message: ByteArray): Int? {
        if (message.size < 17) return null
        val flags = u16(message, 2)
        val qdCount = u16(message, 4)
        if ((flags and 0x8000) != 0) return null // response, not query
        if ((flags and 0x7800) != 0) return null // standard QUERY opcode only
        if (qdCount != 1) return null
        var p = 12
        var labels = 0
        var nameLength = 0
        while (p < message.size && labels++ < 128) {
            val n = message[p].toInt() and 0xff
            p++
            if (n == 0) {
                if (p + 4 > message.size) return null // QTYPE + QCLASS
                return p + 4
            }
            if ((n and 0xc0) != 0 || n > 63 || p + n > message.size) return null
            nameLength += n + 1
            if (nameLength > 254) return null
            for (i in p until p + n) {
                val c = message[i].toInt() and 0xff
                // A literal dot inside one wire label would be ambiguous after
                // joining labels into the hostname used for blocklist matching.
                if (c <= 32 || c >= 127 || c == '.'.code) return null
            }
            p += n
        }
        return null
    }

    fun readQuestionName(message: ByteArray): String? {
        if (questionEnd(message) == null) return null
        var p = 12
        val labels = ArrayList<String>()
        while (p < message.size) {
            val n = message[p++].toInt() and 0xff
            if (n == 0) break
            labels.add(String(message, p, n, Charsets.US_ASCII))
            p += n
        }
        return labels.joinToString(".").lowercase(java.util.Locale.ROOT)
    }

    /** Reject spoofed, mismatched, truncated, or malformed upstream DNS replies. */
    fun isMatchingResponse(query: ByteArray, response: ByteArray): Boolean {
        if (query.size < 17 || response.size < 17) return false
        val queryFlags = u16(query, 2)
        val responseFlags = u16(response, 2)
        if ((queryFlags and 0x8000) != 0 || (queryFlags and 0x7800) != 0) return false
        if ((responseFlags and 0x8000) == 0 || (responseFlags and 0x7800) != 0) return false
        if ((responseFlags and 0x0200) != 0) return false // The service retries TC replies over TCP.
        if (u16(query, 0) != u16(response, 0)) return false
        if (u16(query, 4) != 1 || u16(response, 4) != 1) return false
        val queryEnd = questionEnd(query) ?: return false
        val responseEnd = rawQuestionEnd(response) ?: return false
        return canonicalQuestion(query, queryEnd)?.contentEquals(canonicalQuestion(response, responseEnd) ?: return false) ?: false
    }


    /** DNS names are case-insensitive; preserve the binary QTYPE/QCLASS bytes. */
    private fun canonicalQuestion(message: ByteArray, end: Int): ByteArray? {
        if (end < 17 || end > message.size) return null
        val question = message.copyOfRange(12, end)
        var p = 0
        var labels = 0
        while (p < question.size && labels++ < 128) {
            val size = question[p++].toInt() and 0xff
            if (size == 0) return if (p + 4 == question.size) question else null
            if ((size and 0xc0) != 0 || size > 63 || p + size > question.size) return null
            for (i in p until p + size) {
                val c = question[i].toInt() and 0xff
                if (c in 65..90) question[i] = (c + 32).toByte()
            }
            p += size
        }
        return null
    }

    private fun rawQuestionEnd(message: ByteArray): Int? {
        var p = 12
        var labels = 0
        var nameLength = 0
        while (p < message.size && labels++ < 128) {
            val n = message[p++].toInt() and 0xff
            if (n == 0) return if (p + 4 <= message.size) p + 4 else null
            if ((n and 0xc0) != 0 || n > 63 || p + n > message.size) return null
            nameLength += n + 1
            if (nameLength > 254) return null
            p += n
        }
        return null
    }

    fun makeNxdomain(query: ByteArray): ByteArray? = makeErrorResponse(query, 3)

    /** Return a standards-shaped SERVFAIL for a valid query when upstream DNS is unavailable. */
    fun makeServfail(query: ByteArray): ByteArray? = makeErrorResponse(query, 2)

    /**
     * Build a standards-shaped UDP truncation response when an upstream answer
     * exceeds the safe IPv6-minimum-MTU DNS payload (1232 bytes). The TC bit
     * signals truncation; the VPN TCP/53 path can accept the resolver retry.
     */
    fun makeTruncatedResponse(query: ByteArray): ByteArray? {
        val end = questionEnd(query) ?: return null
        val out = query.copyOfRange(0, end)
        val flags = u16(query, 2)
        val responseFlags = (flags and 0x7910) or 0x8280 // QR + TC + RA; preserve RD/CD
        out[2] = (responseFlags ushr 8).toByte()
        out[3] = responseFlags.toByte()
        out[4] = 0; out[5] = 1 // QDCOUNT
        out[6] = 0; out[7] = 0 // ANCOUNT
        out[8] = 0; out[9] = 0 // NSCOUNT
        out[10] = 0; out[11] = 0 // ARCOUNT
        return out
    }

    private fun makeErrorResponse(query: ByteArray, rcode: Int): ByteArray? {
        if (rcode !in 0..15) return null
        val end = questionEnd(query) ?: return null
        // Return a valid response containing exactly the validated question. Preserve
        // opcode, RD and CD; set QR and RA, clear answer/authority/additional sections.
        val out = query.copyOfRange(0, end)
        val flags = u16(query, 2)
        val responseFlags = (flags and 0x7910) or 0x8080 or rcode
        out[2] = (responseFlags ushr 8).toByte()
        out[3] = responseFlags.toByte()
        out[4] = 0; out[5] = 1 // QDCOUNT
        out[6] = 0; out[7] = 0 // ANCOUNT
        out[8] = 0; out[9] = 0 // NSCOUNT
        out[10] = 0; out[11] = 0 // ARCOUNT (OPT is omitted)
        return out
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
}