package com.guardian.adblock

import java.io.Reader

/**
 * Parses the CSS-only cosmetic subset of AdGuard/uBlock filter syntax.
 *
 * Supports generic rules, domain-scoped rules, excluded domains (~domain),
 * and domain exceptions. Scriptlet/procedural rules are intentionally ignored.
 */
object CosmeticFilterEngine {
    private const val MAX_RULES = 5_000
    private const val MAX_SELECTOR_CHARS = 1_000_000
    /**
     * Ad tokens are matched only at the start of an attribute value, after whitespace,
     * or after a hyphen. A bare substring match like `[class*='ad-banner']` also hides
     * normal UI such as `download-banner`, `head-slot`, `thread-unit` or
     * `download-container`.
     */
    private val BOUNDARY_SAFE_TOKENS = listOf(
        "advertisement",
        "ad-banner",
        "ad-container",
        "ad-slot",
        "ad-unit",
        "ad-placeholder",
        "ad-placement",
        "adbox",
        "ad_box",
        "ad-box"
    )

    /**
     * Korean ad-network slots carry vendor-specific ids and classes rather than the
     * generic `ad-*` naming used by English-language sites, so shipping only the Google
     * markers left their empty wrappers behind in Guardian's own browser. Each marker
     * below names a single ad platform (never a generic word such as `ad` or `banner`),
     * which keeps the positive-identification rule intact.
     */
    private val KOREAN_AD_SLOT_RULES = listOf(
        // Kakao AdFit: `ins.kakao_ad_area`, `div[id^="kakao_ad_"]`, `div[class^="adfit_"]`.
        "##ins.kakao_ad_area",
        "##.kakao_ad_area",
        "##[id^='kakao_ad_area']",
        "##[id^='kakao_ad_']",
        "##[class^='kakao_ad_']",
        "##[class^='adfit_']",
        // Dable: `div[id^="dablewidget_"]`, `div.dable_area`, `iframe[src^="https://api.dable.io"]`.
        "##[id^='dablewidget']",
        "##[id^='dable_widget']",
        "##[class^='dable_']",
        "##.dable_area",
        "##[data-dable-widget]",
        "##iframe[src^='https://api.dable.io']",
        // Taboola recommendation slots.
        "##[id^='taboola']",
        "##[class^='taboola']",
        "##[class*=' taboola']",
        "##[data-taboola]",
        // Criteo display slots.
        "##[id^='criteo']",
        "##[class^='criteo']",
        "##[class*=' criteo']",
        "##iframe[src*='criteo.com']",
        "##iframe[src*='criteo.net']",
        // Mobon: `div[id^="mobonDivBanner_"]`.
        "##[id^='mobonDivBanner']",
        "##[id^='mobon']",
        "##[class^='mobon']",
        "##iframe[src*='mobon.net']",
        // Realclick: `div[class^="realclickInner_"]`, `realdsp.realclick.co.kr` frames.
        "##[class^='realclickInner']",
        "##[id^='realclick']",
        "##iframe[src*='realclick.co.kr']",
        // Widerplanet / TargetingGate SSP slots.
        "##[id^='widerplanet']",
        "##[class^='widerplanet']",
        // Naver ad areas: AdPost, SSP AdPost and `veta.naver.com` ad frames.
        "##[id^='naver_adpost']",
        "##[id^='ssp-adpost']",
        "##[class^='adpost']",
        "##iframe[src*='veta.naver.com']",
        // Adop (`ins.adsbyadop`) and MediaCategory ad servlets.
        "##ins.adsbyadop",
        "##iframe[src*='//www.mediacategory.com/servlet/']",
        // Korean AMP ad slots.
        "##amp-embed"
    )

    private fun boundarySafeSelectors(token: String): List<String> = listOf(
        "##[class^='$token']",
        "##[class*=' $token']",
        "##[class*='-$token']",
        "##[id^='$token']",
        "##[id*='-$token']"
    )

    /** Conservative, generic ad-slot selectors used only by Guardian's own WebView. */
    val DEFAULT_RULES: List<String> = (
        listOf(
            "##.adsbygoogle",
            "##[id^='google_ads']",
            "##[id^='div-gpt-ad']",
            "##[id^='adunit']",
            "###advertisement",
            "###ad-banner",
            "##[aria-label='advertisement' i]",
            "##[aria-label='advertisement space' i]",
            "##[aria-label='sponsored advertisement' i]",
            "##[aria-label='your ad here' i]",
            "##[aria-label$=' advertisement' i]",
            "##[title='advertisement' i]",
            "##[title='advertisement space' i]",
            "##[title='sponsored advertisement' i]",
            "##[title='your ad here' i]",
            "##[title$=' advertisement' i]",
            "##div:has(iframe[src*='doubleclick.net'])",
            "##div:has(iframe[src*='googlesyndication.com'])",
            "##div:has(ins.adsbygoogle)",
            "##.adunit",
            "##.ad-unit",
            "##.ad-slot",
            "##.ad-slot-container",
            "##.advertisement-container",
            "##.advertising-slot",
            "##.ads-container",
            "##[data-ad-container]",
            "##[data-ad-placeholder]",
            "##[data-ad-empty='true']",
            "##[data-ad-status='empty']",
            "##[data-ad-status='blocked']",
            "##.ad-wrapper",
            "##.ad-banner",
            "##.ad-box",
            "##.advertisement-box",
            "##.ad-placeholder",
            "##.ad-placement",
            "##.advert",
            "##.advertisement",
            "##[data-ad]",
            "##[data-ad-slot]",
            "##[data-ad-client]",
            "##[data-ad-unit]",
            "##[aria-label='advertisement']",
            "##iframe[src*='doubleclick.net']",
            "##iframe[src*='googlesyndication.com']",
            "##iframe[src*='adservice.google']",
            "##iframe[id^='google_ads_iframe']",
            "##div[id^='google_ads_iframe']",
            "##[id^='aswift_']",
            "##.google-auto-placed",
            "##[data-google-query-id]",
            "##[data-ad-status='unfilled']",
            "##amp-ad",
            "##ins.adsbygoogle",
            "##[aria-label='Ads']"
        ) + KOREAN_AD_SLOT_RULES + BOUNDARY_SAFE_TOKENS.flatMap(::boundarySafeSelectors)
    ).distinct()

    /** Retain bundled ad-slot coverage when an optional downloaded cosmetic feed is present. */
    fun withBuiltInDefaults(cached: RuleSet): RuleSet =
        merge(listOf(parse(DEFAULT_RULES), cached))

    data class GenericHideRule(
        val selector: String,
        val excludedDomains: Set<String>
    )

    data class DomainHideRule(
        val includedDomains: Set<String>,
        val excludedDomains: Set<String>,
        val selector: String
    )

    data class RuleSet(
        val genericHide: Set<String>,
        val genericHideRules: List<GenericHideRule>,
        val domainHideRules: List<DomainHideRule>,
        val domainExceptions: Map<String, Set<String>>,
        val ignored: Int
    )

    fun parse(lines: List<String>): RuleSet = parse(lines.asSequence())

    /** Parses a cached feed incrementally without materializing every line. */
    fun parse(reader: Reader): RuleSet = parse(reader.buffered().lineSequence())

    fun parse(lines: Sequence<String>): RuleSet {
        val generic = linkedSetOf<String>()
        val genericRules = mutableListOf<GenericHideRule>()
        val domainRules = mutableListOf<DomainHideRule>()
        val exceptions = linkedMapOf<String, MutableSet<String>>()
        var ignored = 0
        var acceptedRules = 0
        var selectorChars = 0

        for (raw in lines) {
            val line = raw.removePrefix("\uFEFF").trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) continue

            val marker = when {
                "#@#" in line -> "#@#"
                "##" in line -> "##"
                else -> null
            } ?: continue

            val parts = line.split(marker, limit = 2)
            if (parts.size != 2) { ignored++; continue }
            val selector = parts[1].trim()
            if (!isSafeCssSelector(selector) || hasBroadAdSubstringSelector(selector)) { ignored++; continue }

            val domainTokens = if (parts[0].isBlank()) emptyList() else parts[0].split(",").map { it.trim().lowercase() }
            val included = domainTokens.filterNot { it.startsWith("~") }.toSet()
            val excluded = domainTokens.filter { it.startsWith("~") }.map { it.removePrefix("~") }.toSet()
            if (domainTokens.any { token ->
                    val domain = token.removePrefix("~")
                    !isValidDomain(domain)
                }) {
                ignored++
                continue
            }
            if (acceptedRules >= MAX_RULES || selectorChars + selector.length > MAX_SELECTOR_CHARS) {
                ignored++
                continue
            }

            if (marker == "#@#") {
                if (included.isEmpty() || excluded.isNotEmpty()) { ignored++; continue }
                included.forEach { domain -> exceptions.getOrPut(domain) { linkedSetOf() }.add(selector) }
                acceptedRules++
                selectorChars += selector.length
            } else if (included.isEmpty()) {
                generic.add(selector)
                genericRules.add(GenericHideRule(selector, excluded))
                acceptedRules++
                selectorChars += selector.length
            } else {
                domainRules.add(DomainHideRule(included, excluded, selector))
                acceptedRules++
                selectorChars += selector.length
            }
        }

        return RuleSet(
            genericHide = generic,
            genericHideRules = genericRules,
            domainHideRules = domainRules,
            domainExceptions = exceptions.mapValues { it.value.toSet() },
            ignored = ignored
        )
    }

    /** Combines independently parsed filter sources while keeping exceptions global. */
    fun merge(ruleSets: Iterable<RuleSet>): RuleSet {
        val generic = linkedSetOf<String>()
        val genericRules = mutableListOf<GenericHideRule>()
        val domainRules = mutableListOf<DomainHideRule>()
        val exceptions = linkedMapOf<String, MutableSet<String>>()
        var ignored = 0
        for (rules in ruleSets) {
            generic.addAll(rules.genericHide)
            genericRules.addAll(rules.genericHideRules)
            domainRules.addAll(rules.domainHideRules)
            rules.domainExceptions.forEach { (domain, selectors) ->
                exceptions.getOrPut(domain) { linkedSetOf() }.addAll(selectors)
            }
            ignored += rules.ignored
        }
        return RuleSet(generic, genericRules, domainRules, exceptions.mapValues { it.value.toSet() }, ignored)
    }

    /** Returns CSS selectors to hide for the current document hostname. */
    fun selectorsForHost(rules: RuleSet, hostname: String): Set<String> {
        val host = hostname.trimEnd('.').lowercase()
        if (!isValidDomain(host)) return emptySet()

        fun matches(domain: String): Boolean = host == domain || host.endsWith(".$domain")
        val hidden = linkedSetOf<String>()
        rules.genericHideRules.forEach { rule ->
            if (rule.excludedDomains.none(::matches)) hidden.add(rule.selector)
        }
        rules.domainHideRules.forEach { rule ->
            if (rule.includedDomains.any(::matches) && rule.excludedDomains.none(::matches)) {
                hidden.add(rule.selector)
            }
        }
        val exceptions = rules.domainExceptions
            .filterKeys(::matches)
            .values
            .flatten()
            .toSet()
        hidden.removeAll(exceptions)
        return hidden
    }

    /** CSS payload for a document renderer; no JavaScript or HTML is accepted. */
    fun cssForHost(rules: RuleSet, hostname: String): String =
        selectorsForHost(rules, hostname).joinToString("\n") { "$it { display: none !important; }" }

    private val unsupportedCosmeticSyntax = listOf(
        ":contains(",
        ":has-text(",
        ":matches-css",
        ":matches-attr(",
        ":matches-path(",
        ":matches-prop(",
        ":matches-url(",
        ":xpath(",
        ":upward(",
        ":remove(",
        ":style(",
        ":watch-attr(",
        ":min-text-length(",
        ":max-text-length("
    )

    private val attributeSubstringSelector = Regex(
        """\[\s*([a-z-]+)\s*(\*=|\${'$'}=)\s*(?:"([^"]*)"|'([^']*)'|([^\]]*?))\s*[isIS]?\s*\]"""
    )

    /** Ad tokens that collide with unrelated names when matched mid-word. */
    private val broadAdToken = Regex(
        "^(?:ad|ads|adv|advert|adverts|advertise|advertised|advertisement|advertising|adbox|adslot|adunit)(?:$|[-_.\\s].*)"
    )

    private val substringMatchAttributes = setOf("class", "id", "aria-label", "title")

    /**
     * Downloaded cosmetic feeds must not reintroduce broad substring selectors such as
     * `[class*='ad-banner']`, `[id*='ad-slot']` or `[title*='advertisement']`. A needle that
     * begins with whitespace or a hyphen carries a token boundary and stays accepted, as do
     * `^=` prefix selectors and exact class/id/attribute selectors.
     */
    private fun hasBroadAdSubstringSelector(value: String): Boolean {
        for (match in attributeSubstringSelector.findAll(value)) {
            val attribute = match.groupValues[1].lowercase()
            if (attribute !in substringMatchAttributes) continue
            val needle = match.groupValues[3].ifEmpty { match.groupValues[4] }
                .ifEmpty { match.groupValues[5] }
            if (needle.isEmpty() || needle.first() in charArrayOf(' ', '\t', '-', '_')) continue
            if (broadAdToken.containsMatchIn(needle.lowercase())) return true
        }
        return false
    }

    private fun isSafeCssSelector(value: String): Boolean {
        if (value.isBlank() || value.length > 512) return false
        if (value.any { it == '{' || it == '}' || it == '<' || it == '>' || it == '\u0000' }) return false
        val normalized = value.lowercase()
        if (normalized.startsWith("+js(") || unsupportedCosmeticSyntax.any(normalized::contains)) return false
        if (normalized.contains("url(") || normalized.contains("@import")) return false
        return true
    }

    private fun isValidDomain(value: String): Boolean {
        if (value.isBlank() || value.length > 253 || value.startsWith("~")) return false
        return value.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }
}
