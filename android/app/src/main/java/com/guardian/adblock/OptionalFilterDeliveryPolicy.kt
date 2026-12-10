package com.guardian.adblock

/** Third-party feeds without an approved signed mirror may use only immutable pinned upstream URLs. */
internal object OptionalFilterDeliveryPolicy {
    private val pinnedUpstreamSources = setOf("security", "android_ads")

    fun shouldFallbackToPinnedUpstream(
        sourceId: String,
        manifestNotPublished: Boolean
    ): Boolean = manifestNotPublished && sourceId in pinnedUpstreamSources
}
