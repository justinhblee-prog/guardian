package com.guardian.adblock

import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

internal data class PremiumProfileAutomationDecision(
    val profile: PremiumSecurityProfilePolicy.Profile,
    val keepThreatProtectionEnabled: Boolean = true,
    val keepAndroidAppAdProtectionEnabled: Boolean = true
)

/** Deterministic network-to-profile policy. Unknown connectivity never changes the user's profile. */
internal object PremiumProfileAutomationPolicy {
    private fun profile(key: String): PremiumSecurityProfilePolicy.Profile =
        PremiumSecurityProfilePolicy.profiles.first { it.key == key }

    fun decisionForNetwork(isMetered: Boolean?): PremiumProfileAutomationDecision? =
        when (isMetered) {
            true -> PremiumProfileAutomationDecision(profile("light"))
            false -> PremiumProfileAutomationDecision(profile("balanced"))
            null -> null
        }

    fun decisionForNetwork(
        automationEnabled: Boolean,
        isMetered: Boolean?
    ): PremiumProfileAutomationDecision? =
        if (automationEnabled) decisionForNetwork(isMetered) else null

    fun shouldMonitorNetworkAutomation(
        networkAutomationEnabled: Boolean,
        batteryAutomationEnabled: Boolean,
        entitled: Boolean
    ): Boolean = networkAutomationEnabled && !batteryAutomationEnabled && entitled

    /** A physical network without NOT_METERED is metered; invalid/unknown networks do not switch profiles. */
    fun meteredFromNetworkCapabilities(
        hasInternet: Boolean,
        isValidated: Boolean,
        hasNotMeteredCapability: Boolean?
    ): Boolean? = if (hasInternet && isValidated) hasNotMeteredCapability?.not() else null

    /** Replace pending refresh only when the selected target or mandatory filters actually change. */
    fun shouldReplaceRefreshWork(
        currentProfileKey: String,
        targetProfileKey: String,
        baselineEnabled: Boolean
    ): Boolean = currentProfileKey != targetProfileKey || !baselineEnabled
}

internal object PremiumProfileAutomationManager {
    const val KEY_ENABLED = "premium_profile_automation_enabled"
    const val KEY_LAST_NETWORK_CLASS = "premium_profile_automation_last_network_class"
    const val ACTION_PROFILE_AUTOMATION_CHANGED = "com.guardian.adblock.PROFILE_AUTOMATION_CHANGED"
    private const val PROFILE_REFRESH_WORK = "guardian_premium_profile_refresh"

    fun isEntitled(context: Context): Boolean =
        BuildConfig.DEBUG ||
            runCatching { LicenseEntitlementStore.current(context) != null }.getOrDefault(false)

    /**
     * Metered networks use the light community DNS list; validated unmetered
     * networks use balanced. Malware/phishing and Android app-ad protection
     * remain enabled in both automatic modes.
     */
    fun applyForNetwork(context: Context, isMetered: Boolean?): Boolean {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        if (!isEntitled(appContext) || prefs.getBoolean(GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, false)) return false
        val decision = PremiumProfileAutomationPolicy.decisionForNetwork(
            prefs.getBoolean(KEY_ENABLED, false),
            isMetered
        ) ?: return false
        val current = FilterListManager.selectedProfile(appContext)
        val networkClass = if (isMetered == true) "metered" else "unmetered"
        val baselineEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false) &&
            prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
        val cachesReady = runCatching {
            FilterListManager.hasCachedList(appContext) &&
                FilterListManager.cachedProfile(appContext).key == decision.profile.filterProfileKey &&
                FilterListManager.hasCachedSecurityList(appContext) &&
                FilterListManager.hasCachedAndroidAdsList(appContext)
        }.getOrDefault(false)
        val profileChanged = PremiumProfileAutomationPolicy.shouldReplaceRefreshWork(
            current.key,
            decision.profile.filterProfileKey,
            baselineEnabled
        )
        if (!profileChanged) {
            if (prefs.getString(KEY_LAST_NETWORK_CLASS, null) != networkClass) {
                prefs.edit().putString(KEY_LAST_NETWORK_CLASS, networkClass).apply()
            }
            // NetworkCapabilities can be delivered repeatedly while Android
            // validates or updates a connection. Keep an in-flight refresh for
            // the same target instead of cancelling/restarting it on each event.
            if (!cachesReady) enqueueProfileRefresh(appContext, replaceExisting = false)
            return false
        }

        val saved = prefs.edit()
            .putString(FilterListManager.KEY_FILTER_PROFILE, decision.profile.filterProfileKey)
            .putBoolean(FilterListManager.KEY_SECURITY_ENABLED, decision.keepThreatProtectionEnabled)
            .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, decision.keepAndroidAppAdProtectionEnabled)
            .putString(KEY_LAST_NETWORK_CLASS, networkClass)
            .commit()
        if (!saved) return false

        if (cachesReady) {
            if (GuardianVpnService.isTunnelActive()) {
                appContext.startService(
                    Intent(appContext, GuardianVpnService::class.java)
                        .setAction(GuardianVpnService.ACTION_RELOAD_RULES)
                )
            }
        } else {
            // A real target change must supersede a refresh for the previous profile.
            enqueueProfileRefresh(appContext, replaceExisting = true)
        }
        appContext.sendBroadcast(
            Intent(ACTION_PROFILE_AUTOMATION_CHANGED).setPackage(appContext.packageName)
        )
        return true
    }

    private fun enqueueProfileRefresh(context: Context, replaceExisting: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<FilterUpdateWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(FilterUpdateWorker.KEY_FORCE_REFRESH to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            PROFILE_REFRESH_WORK,
            if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }
}
