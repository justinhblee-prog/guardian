package com.guardian.adblock

/**
 * Reusable presets for applying a coherent set of existing Guardian protection
 * controls. Presets only select filter sources and toggles; they do not claim
 * to provide app-level traffic inspection or bypass Android VPN limitations.
 */
object PremiumSecurityProfilePolicy {
    data class Profile(
        val key: String,
        val label: String,
        val description: String,
        val filterProfileKey: String,
        val securityFilterEnabled: Boolean,
        val androidAdsFilterEnabled: Boolean
    )

    val profiles: List<Profile> = listOf(
        Profile(
            key = "balanced",
            label = "균형",
            description = "일상적인 광고·추적 차단과 Android 광고 SDK 보호",
            filterProfileKey = "adguard",
            securityFilterEnabled = false,
            androidAdsFilterEnabled = true
        ),
        Profile(
            key = "strict",
            label = "강력",
            description = "강력한 DNS 필터와 위협 인텔리전스·앱 광고 필터",
            filterProfileKey = "hagezi_pro",
            securityFilterEnabled = true,
            androidAdsFilterEnabled = true
        ),
        Profile(
            key = "light",
            label = "가벼움",
            description = "가벼운 DNS 필터만 적용해 호환성 우선",
            filterProfileKey = "1hosts_lite",
            securityFilterEnabled = false,
            androidAdsFilterEnabled = false
        )
    )

    fun find(key: String?): Profile = profiles.firstOrNull { it.key == key } ?: profiles.first()

    fun profileForFilterSettings(
        filterProfileKey: String,
        securityFilterEnabled: Boolean,
        androidAdsFilterEnabled: Boolean
    ): Profile? = profiles.firstOrNull {
        it.filterProfileKey == filterProfileKey &&
            it.securityFilterEnabled == securityFilterEnabled &&
            it.androidAdsFilterEnabled == androidAdsFilterEnabled
    }
}
