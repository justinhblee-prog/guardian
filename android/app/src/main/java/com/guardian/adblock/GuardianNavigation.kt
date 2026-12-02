package com.guardian.adblock

/** The shared, approved Guardian navigation hierarchy for Android and Windows. */
data class GuardianNavigationItem(val id: String, val icon: String, val label: String)

object GuardianNavigation {
    const val LICENSE_PREMIUM_LABEL = "라이선스 및 프리미엄"

    val primaryItems = listOf(
        GuardianNavigationItem("home", "⌂", "홈"),
        GuardianNavigationItem("protection", "◈", "보호"),
        GuardianNavigationItem("app-exclusions", "▣", "앱 제외"),
        GuardianNavigationItem("activity", "▤", "활동"),
        GuardianNavigationItem("settings", "⚙", "설정")
    )

    val settingsItems = listOf("general", "filtering", "license-premium", "support", "info", "exit")

    fun backTarget(tab: String): String? = when (tab) {
        "settings" -> "home"
        "settings-general", "settings-support", "settings-info", "rules", "premium" -> "settings"
        "updates" -> "settings-general"
        "app-exclusions" -> "home"
        else -> null
    }

    fun isSettingsDestination(tab: String): Boolean =
        tab in setOf("settings", "settings-general", "settings-support", "settings-info", "updates", "rules", "premium")
}
