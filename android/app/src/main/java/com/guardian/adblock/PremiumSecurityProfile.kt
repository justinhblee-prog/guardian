package com.guardian.adblock

/**
 * User-selectable PRO protection presets. Every preset keeps malware/phishing
 * and Android app-ad protection enabled; only the primary community list
 * strength changes. Automatic context switching is intentionally separate.
 */
internal enum class PremiumSecurityProfile(
    val id: String,
    val title: String,
    val description: String,
    val filterProfileKey: String
) {
    BALANCED(
        id = "balanced",
        title = "균형 보호",
        description = "AdGuard 권장 목록과 악성코드·피싱 및 Android 앱 광고 SDK 보호를 함께 적용합니다.",
        filterProfileKey = "adguard"
    ),
    STRICT(
        id = "strict",
        title = "강화 보호",
        description = "HaGeZi Pro 목록을 사용합니다. 사이트·앱 호환성이 달라질 수 있습니다.",
        filterProfileKey = "hagezi_pro"
    ),
    LIGHT(
        id = "light",
        title = "가벼운 보호",
        description = "1Hosts Lite 목록으로 기본 호환성을 우선하면서 보안·앱 광고 보호는 유지합니다.",
        filterProfileKey = "1hosts_lite"
    );

    companion object {
        fun fromFilterProfileKey(key: String?): PremiumSecurityProfile =
            entries.firstOrNull { it.filterProfileKey == key } ?: BALANCED
    }
}
