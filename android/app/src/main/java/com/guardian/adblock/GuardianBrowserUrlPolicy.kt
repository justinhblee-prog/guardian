package com.guardian.adblock

import java.net.URI

/** Validates URLs before opening them in Guardian's internal WebView. */
object GuardianBrowserUrlPolicy {
    fun normalize(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        val candidate = if ("://" in value) value else "https://$value"
        return runCatching {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if (scheme !in setOf("http", "https") || host.isNullOrBlank() ||
                uri.rawUserInfo != null || host.any { it.isWhitespace() }) {
                null
            } else {
                uri.toASCIIString()
            }
        }.getOrNull()
    }
}
