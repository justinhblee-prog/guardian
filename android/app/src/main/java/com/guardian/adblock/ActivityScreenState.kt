package com.guardian.adblock

/** Keeps the selected workspace tab stable when Android recreates the Activity. */
internal object ActivityScreenState {
    private val supportedTabs = setOf("home", "protection", "app-exclusions", "activity", "premium", "rules", "settings", "updates", "settings-general", "settings-support", "settings-info")

    fun restoreTab(savedTab: String?, persistedTab: String? = null): String =
        savedTab?.takeIf { it in supportedTabs }
            ?: persistedTab?.takeIf { it in supportedTabs }
            ?: "home"

    /** The PRO CTA opens Premium and requests focus on its activation input. */
    fun shouldFocusLicenseActivation(tab: String, requested: Boolean): Boolean =
        requested && tab == "premium"
}
