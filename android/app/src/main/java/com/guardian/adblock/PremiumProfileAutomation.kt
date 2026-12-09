package com.guardian.adblock

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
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

    /**
     * Resolve both independent automation inputs into one deterministic profile.
     * Critical battery/power-save wins first, then charging, then network plan.
     * Enabling one automation never silently disables the other.
     */
    fun resolveAutomaticProfile(
        batteryAutomationEnabled: Boolean,
        batteryPercent: Int,
        charging: Boolean,
        powerSaveMode: Boolean,
        networkAutomationEnabled: Boolean,
        isMetered: Boolean?
    ): PremiumSecurityProfilePolicy.Profile? {
        if (batteryAutomationEnabled && (powerSaveMode || batteryPercent <= 20)) {
            return PremiumSecurityProfilePolicy.find("light")
        }
        if (batteryAutomationEnabled && charging) {
            return PremiumSecurityProfilePolicy.find("strict")
        }
        if (networkAutomationEnabled) {
            return decisionForNetwork(isMetered)?.profile
        }
        if (batteryAutomationEnabled) {
            return PremiumSecurityProfilePolicy.find("balanced")
        }
        return null
    }

    fun shouldMonitorNetworkAutomation(
        networkAutomationEnabled: Boolean,
        batteryAutomationEnabled: Boolean,
        entitled: Boolean
    ): Boolean = networkAutomationEnabled && entitled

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
        if (!isEntitled(appContext)) return false

        val batteryAutomationEnabled = prefs.getBoolean(GuardianVpnService.KEY_AUTO_CONTEXT_PROFILE, false)
        val battery = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 100
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = plugged != 0
        val powerSaveMode = (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isPowerSaveMode == true
        val networkAutomationEnabled = prefs.getBoolean(KEY_ENABLED, false)
        val targetProfile = PremiumProfileAutomationPolicy.resolveAutomaticProfile(
            batteryAutomationEnabled = batteryAutomationEnabled,
            batteryPercent = batteryPercent,
            charging = charging,
            powerSaveMode = powerSaveMode,
            networkAutomationEnabled = networkAutomationEnabled,
            isMetered = isMetered
        ) ?: return false

        val current = FilterListManager.selectedProfile(appContext)
        val currentSecurityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
        val currentAndroidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
        val targetSecurityEnabled = OptionalFilterProfilePolicy.resolve(
            targetProfile.securityFilterEnabled,
            currentSecurityEnabled,
            prefs.getBoolean("security_filter_user_choice_v1", false)
        )
        val targetAndroidAdsEnabled = OptionalFilterProfilePolicy.resolve(
            targetProfile.androidAdsFilterEnabled,
            currentAndroidAdsEnabled,
            prefs.getBoolean("android_ads_filter_user_choice_v1", false)
        )
        val networkClass = when (isMetered) {
            true -> "metered"
            false -> "unmetered"
            null -> "unknown"
        }
        val profileChanged = current.key != targetProfile.filterProfileKey ||
            currentSecurityEnabled != targetSecurityEnabled ||
            currentAndroidAdsEnabled != targetAndroidAdsEnabled
        val cachesReady = runCatching {
            FilterListManager.hasCachedList(appContext) &&
                FilterListManager.cachedProfile(appContext).key == targetProfile.filterProfileKey &&
                (!targetSecurityEnabled || FilterListManager.hasCachedSecurityList(appContext)) &&
                (!targetAndroidAdsEnabled || FilterListManager.hasCachedAndroidAdsList(appContext))
        }.getOrDefault(false)

        if (!profileChanged) {
            if (prefs.getString(KEY_LAST_NETWORK_CLASS, null) != networkClass) {
                prefs.edit().putString(KEY_LAST_NETWORK_CLASS, networkClass).apply()
            }
            if (!cachesReady) enqueueProfileRefresh(appContext, replaceExisting = false)
            return false
        }

        val saved = prefs.edit()
            .putString(FilterListManager.KEY_FILTER_PROFILE, targetProfile.filterProfileKey)
            .putBoolean(FilterListManager.KEY_SECURITY_ENABLED, targetSecurityEnabled)
            .putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, targetAndroidAdsEnabled)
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
