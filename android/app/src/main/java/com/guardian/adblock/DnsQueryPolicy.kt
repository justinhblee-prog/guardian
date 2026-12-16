package com.guardian.adblock

/**
 * Shared decision path for DNS-over-UDP and DNS-over-TCP.
 * Keeps allow/block precedence and upstream-failure behavior identical for both transports.
 */
internal object DnsQueryPolicy {
    data class Result(
        val domain: String,
        val response: ByteArray,
        val blocked: Boolean,
        val forwarded: Boolean
    )

    fun resolve(query: ByteArray, upstream: (ByteArray) -> ByteArray?): Result? =
        resolve(query, null, upstream)

    fun resolve(
        query: ByteArray,
        cache: DnsResponseCache?,
        upstream: (ByteArray) -> ByteArray?
    ): Result? {
        val domain = DomainFilter.readQuestionName(query) ?: return null
        if (DomainFilter.isBlocked(domain)) {
            // Blocked domains are always answered locally and never read from or
            // written to the upstream response cache.
            val response = DomainFilter.makeNxdomain(query) ?: return null
            return Result(domain, response, blocked = true, forwarded = false)
        }

        cache?.get(query)?.let { cached ->
            return Result(domain, cached, blocked = false, forwarded = true)
        }

        val forwardedResponse = try {
            upstream(query)?.takeIf {
                DomainFilter.isMatchingResponse(query, it) &&
                    !DnsUpstreamProbe.isRetryableResolverError(it)
            }
        } catch (_: Exception) {
            null
        }
        if (forwardedResponse != null) cache?.put(query, forwardedResponse)
        val response = forwardedResponse ?: DomainFilter.makeServfail(query) ?: return null
        return Result(domain, response, blocked = false, forwarded = forwardedResponse != null)
    }
}
