package com.guardian.adblock

import java.util.Locale

internal enum class PremiumDnsThreatLevel { REVIEW, HIGH }

internal data class PremiumDnsThreatSignal(
    val domain: String,
    val level: PremiumDnsThreatLevel,
    val blocked: Boolean,
    val indicators: List<String>
)

/**
 * On-device DNS threat triage. Signals are advisory: they never change DNS
 * blocking decisions and do not claim that a domain is malicious.
 */
internal object PremiumDnsThreatDetector {
    private val suspiciousTerms = setOf(
        "account", "bank", "confirm", "crypto", "login", "password",
        "payment", "secure", "signin", "update", "verify", "wallet"
    )
    private val brandRoots = mapOf(
        "apple" to setOf("apple.com"),
        "amazon" to setOf("amazon.com", "amazon.co.uk", "amazon.de", "amazon.co.jp"),
        "google" to setOf("google.com", "google.co.uk", "google.de", "google.co.jp"),
        "microsoft" to setOf("microsoft.com", "microsoftonline.com"),
        "paypal" to setOf("paypal.com", "paypal.co.uk", "paypal.de"),
        "facebook" to setOf("facebook.com"),
        "instagram" to setOf("instagram.com"),
        "netflix" to setOf("netflix.com"),
        "whatsapp" to setOf("whatsapp.com"),
        "binance" to setOf("binance.com"),
        "coinbase" to setOf("coinbase.com"),
        "steam" to setOf("steampowered.com", "steamcommunity.com")
    )

    private fun isValidHost(host: String): Boolean {
        if (host.length !in 1..253 || host.startsWith('.') || host.endsWith('.')) return false
        return host.split('.').all { label ->
            label.length in 1..63 &&
                label.first() != '-' && label.last() != '-' &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }
    }

    private fun hasBrandImpersonation(host: String): Boolean =
        brandRoots.any { (brand, officialRoots) ->
            val brandLabel = host.split('.').any { label ->
                label == brand || label.startsWith(brand + "-") || label.endsWith("-" + brand) ||
                    label.startsWith(brand + "login") || label.startsWith(brand + "secure") ||
                    label.startsWith(brand + "verify")
            }
            brandLabel && officialRoots.none { host == it || host.endsWith("." + it) }
        }

    private fun hasHighEntropyLabel(host: String): Boolean = host.split('.').any { label ->
        if (label.length < 20) return@any false
        val digits = label.count(Char::isDigit)
        val distinct = label.toSet().size
        digits >= 3 && distinct >= 10
    }

    fun analyze(domain: String, blocked: Boolean, forwarded: Boolean): PremiumDnsThreatSignal? {
        if (!blocked && !forwarded) return null
        val host = domain.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (!isValidHost(host)) return null

        val labels = host.split('.')
        val brandImpersonation = hasBrandImpersonation(host)
        val punycode = labels.any { it.startsWith("xn--") }
        val suspiciousKeyword = labels.any { label ->
            label in suspiciousTerms || suspiciousTerms.any { term ->
                label.startsWith(term + "-") || label.endsWith("-" + term)
            }
        }
        val otherBlockRule = blocked &&
            DomainFilter.classifyBlockedDomain(host) == DomainFilter.BlockCategory.OTHER

        val indicators = buildList {
            if (brandImpersonation) add("유명 서비스 브랜드명이 공식 도메인이 아닌 호스트에 포함되어 있습니다.")
            if (punycode) add("국제화 도메인(Punycode) 표기가 포함되어 있습니다.")
            if (suspiciousKeyword) add("로그인·인증·결제·지갑 관련 키워드가 호스트에 포함되어 있습니다.")
            if (labels.size >= 5) add("하위 도메인이 비정상적으로 많습니다.")
            if (hasHighEntropyLabel(host)) add("길고 무작위 형태의 하위 도메인이 포함되어 있습니다.")
            if (otherBlockRule) add("광고·추적 분류 이외의 차단 규칙과 일치했습니다.")
        }
        if (indicators.isEmpty()) return null

        val high = brandImpersonation || (punycode && suspiciousKeyword)
        return PremiumDnsThreatSignal(
            domain = host,
            level = if (high) PremiumDnsThreatLevel.HIGH else PremiumDnsThreatLevel.REVIEW,
            blocked = blocked,
            indicators = indicators
        )
    }
}
