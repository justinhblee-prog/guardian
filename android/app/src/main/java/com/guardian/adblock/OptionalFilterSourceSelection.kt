package com.guardian.adblock

/** Optional feeds are independent switches; the VPN rule loader must honor each one exactly. */
internal enum class OptionalFilterSource {
    SECURITY,
    ANDROID_ADS
}

internal object OptionalFilterSourceSelection {
    fun enabledSources(
        securityEnabled: Boolean,
        androidAdsEnabled: Boolean
    ): List<OptionalFilterSource> = buildList {
        if (securityEnabled) add(OptionalFilterSource.SECURITY)
        if (androidAdsEnabled) add(OptionalFilterSource.ANDROID_ADS)
    }
}
