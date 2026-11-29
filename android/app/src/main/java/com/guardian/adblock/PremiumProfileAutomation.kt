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
    val profile: PremiumSecurityProfile,
    val keepThreatProtectionEnabled: Boolean = true,
    val keepAndroidAppAdProtectionEnabled: Boolean = true
)

/** Deterministic network-to-profile policy. Unknown connectivity never changes the user's profile. */
internal object PremiumProfileAutomationPolicy {
    fun decisionForNetwork(isMetered: Boolean?): PremiumProfileAutomationDecision? =
        when (isMetered) {
            true -> PremiumProfileAutomationDecision(PremiumSecurityProfile.LIGHT)
            false -> PremiumProfileAutomationDecision(PremiumSecurityProfile.BALANCED)
            null -> null
        }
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
     * Metered networks use the light profile; validated unmetered networks use balanced.
     * Both malware/phishing and Android app-ad protection remain enabled in either mode.
     */
    fun applyForNetwork(context: Context, isMetered: Boolean?): Boolean {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false) || !isEntitled(appContext)) return false
        val decision = PremiumProfileAutomationPolicy.decisionForNetwork(isMetered) ?: return false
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
        if (current.key == decision.profile.filterProfileKey && baselineEnabled && cachesReady) {
            if (prefs.getString(KEY_LAST_NETWORK_CLASS, null) != networkClass) {
                prefs.edit().putString(KEY_LAST_NETWORK_CLASS, networkClass).apply()
            }
            return false
        }

        val saved = prefs.edit()
            .putString(FilterListManager.KEY_FILTER_PROFILE, decision.profile.filterProfileKey)
            .putBoolean(FilterListManager.KEY_SECURITY_ENABLED, decision.keepThreatProtectionEnabled)
            .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, decision.keepAndroidAppAdProtectionEnabled)
            .putString(KEY_LAST_NETWORK_CLASS, if (isMetered == true) "metered" else "unmetered")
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
            enqueueProfileRefresh(appContext)
        }
        appContext.sendBroadcast(
            Intent(ACTION_PROFILE_AUTOMATION_CHANGED).setPackage(appContext.packageName)
        )
        return true
    }

    private fun enqueueProfileRefresh(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<FilterUpdateWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(FilterUpdateWorker.KEY_FORCE_REFRESH to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            PROFILE_REFRESH_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
