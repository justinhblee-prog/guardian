package com.guardian.adblock

import android.content.Context
import java.util.Locale

/**
 * Host-level request blocking for Guardian's own WebView.
 *
 * The VPN tunnel only sees DNS lookups, and only while protection is running, so the
 * built-in browser could still fetch ad and tracker hosts over HTTPS: the DNS answer was
 * blocked, but a page that had already resolved (or that was loaded while the tunnel was
 * off) kept rendering ad frames, which then collapsed into the empty boxes users report.
 * This filter drops those requests inside the WebView itself.
 *
 * The bundled baseline asset is always active. Downloaded community feeds are consulted
 * through [DomainFilter], which the VPN service already keeps in memory, so the browser
 * gets the full rule set without parsing a second copy of those large lists.
 */
class BrowserRequestFilter private constructor(
    private val bundledBlocked: Set<String>,
    private val bundledAllowed: Set<String>,
    private val userBlocked: Set<String>,
    private val userAllowed: Set<String>
) {
    /** Rules that are always available, even before any downloaded feed is loaded. */
    val bundledRuleCount: Int get() = bundledBlocked.size

    val userRuleCount: Int get() = userBlocked.size + userAllowed.size

    /**
     * True when a request to this host must be answered locally.
     *
     * Explicit allow rules (bundle, user, or downloaded feed) always win, so a site the
     * user allowed is never broken by the extra browser-side rules.
     */
    fun blocksHost(hostname: String?): Boolean {
        val host = normalizeHost(hostname) ?: return false
        if (matchesDomainOrParent(host, userAllowed)) return false
        if (matchesDomainOrParent(host, bundledAllowed)) return false
        if (DomainFilter.isAllowed(host)) return false
        if (matchesDomainOrParent(host, userBlocked)) return true
        if (matchesDomainOrParent(host, bundledBlocked)) return true
        return DomainFilter.isBlocked(host)
    }

    /**
     * Sub-resources only. An explicit top-level navigation stays in the user's hands so
     * the address bar never shows a page that the app refused to load silently.
     */
    fun shouldBlockRequest(isForMainFrame: Boolean, scheme: String?, hostname: String?): Boolean {
        if (isForMainFrame) return false
        val protocol = scheme?.lowercase(Locale.ROOT)
        if (protocol != "http" && protocol != "https") return false
        return blocksHost(hostname)
    }

    companion object {
        internal const val BUNDLED_ASSET = "filter_rules.txt"

        /** Baseline used when the bundled asset cannot be read. */
        private val FALLBACK_BLOCKED: Set<String> = FilterRuleParser.parse(
            DomainFilter.bootstrapRuleLines()
        ).blocked

        fun fromParsed(
            parsed: FilterRuleParser.Parsed?,
            userBlock: Collection<String> = emptyList(),
            userAllow: Collection<String> = emptyList()
        ): BrowserRequestFilter {
            val bundled = buildSet {
                if (parsed == null) addAll(FALLBACK_BLOCKED)
                else {
                    addAll(parsed.blocked)
                    addAll(parsed.importantBlocked)
                }
            }
            return BrowserRequestFilter(
                bundledBlocked = bundled,
                bundledAllowed = normalizeAll(parsed?.allowed.orEmpty()),
                userBlocked = normalizeAll(userBlock),
                userAllowed = normalizeAll(userAllow)
            )
        }

        /** Loads the bundled baseline and the user's own block/allow entries. */
        fun load(context: Context): BrowserRequestFilter {
            val prefs = context.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
            val userBlock = readDomains(prefs.getString(GuardianVpnService.KEY_USER_BLOCK, null))
            val userAllow = readDomains(prefs.getString(GuardianVpnService.KEY_USER_ALLOW, null))
            val parsed = runCatching {
                context.assets.open(BUNDLED_ASSET).bufferedReader(Charsets.UTF_8)
                    .use(FilterRuleParser::parse)
            }.getOrNull()
            return fromParsed(parsed, userBlock, userAllow)
        }

        internal fun readDomains(raw: String?): List<String> =
            raw.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        internal fun normalizeHost(hostname: String?): String? {
            val host = hostname?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return null
            if (host.isEmpty() || host.length > 253) return null
            return host
        }

        internal fun matchesDomainOrParent(domain: String, rules: Set<String>): Boolean {
            if (rules.isEmpty()) return false
            var candidate = domain
            while (true) {
                if (candidate in rules) return true
                val separator = candidate.indexOf('.')
                if (separator < 0) return false
                candidate = candidate.substring(separator + 1)
            }
        }

        private fun normalizeAll(values: Collection<String>): Set<String> = buildSet {
            values.forEach { value ->
                val domain = value.trim().trimEnd('.').lowercase(Locale.ROOT)
                if (domain.isNotEmpty() && domain.length <= 253) add(domain)
            }
        }
    }
}
