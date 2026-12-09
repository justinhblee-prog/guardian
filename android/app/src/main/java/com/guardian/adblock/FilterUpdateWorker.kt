package com.guardian.adblock

import android.content.Context
import android.content.Intent
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Periodically refreshes enabled DNS filter sources while a network is available. */
class FilterUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        val forceRefresh = inputData.getBoolean(KEY_FORCE_REFRESH, false)
        if (!forceRefresh && !prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true)) return Result.success()

        var guardianBaseUpdated = false
        return try {
            val now = System.currentTimeMillis()
            val interval = FilterUpdateScheduler.normalizeInterval(
                prefs.getLong(FilterListManager.KEY_UPDATE_INTERVAL_MS, FilterUpdateScheduler.DEFAULT_INTERVAL_MS)
            )
            var optionalFailure = false
            val manifestBaseUrl = FilterDistributionSettings.configuredGuardianOwnedBaseUrl(applicationContext)
            val manifestPublicKey = BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY
            if (manifestBaseUrl.isNotBlank() && manifestPublicKey.isNotBlank()) {
                val guardianBaseCacheReady = FilterListManager.hasCachedGuardianBaseList(applicationContext)
                if (forceRefresh || FilterUpdatePolicy.isDue(
                    guardianBaseCacheReady,
                    FilterListManager.lastGuardianBaseUpdatedAt(applicationContext),
                    interval,
                    now
                )) {
                    try {
                        FilterListManager.updateGuardianBase(applicationContext)
                        guardianBaseUpdated = true
                        prefs.edit().remove(FilterListManager.KEY_GUARDIAN_BASE_LAST_ERROR).apply()
                    } catch (error: Exception) {
                        prefs.edit().putString(
                            FilterListManager.KEY_GUARDIAN_BASE_LAST_ERROR,
                            SafeFailureSummary.codeFor(error)
                        ).apply()
                        optionalFailure = FilterUpdatePolicy.accumulateRetryNeeded(optionalFailure, guardianBaseCacheReady)
                        android.util.Log.w(
                            "Guardian",
                            "Guardian-owned signed filter refresh failed: ${SafeFailureSummary.codeFor(error)}"
                        )
                    }
                }
            }

            val selectedProfile = FilterListManager.selectedProfile(applicationContext)
            val cachedProfile = FilterListManager.cachedProfile(applicationContext)
            val baseCacheReady = FilterListManager.hasCachedList(applicationContext) &&
                selectedProfile.key == cachedProfile.key

            // A retry caused by an optional list failure must not download the
            // already successful base list again. Each source has its own age.
            val baseUpdateDue = forceRefresh || FilterUpdatePolicy.isDue(
                baseCacheReady, FilterListManager.lastUpdatedAt(applicationContext), interval, now
            )
            var baseUpdateSucceeded = false
            if (baseUpdateDue) {
                try {
                    FilterListManager.update(applicationContext)
                    baseUpdateSucceeded = true
                } catch (error: Exception) {
                    prefs.edit().putString(
                        FilterListManager.KEY_LAST_ERROR,
                        SafeFailureSummary.codeFor(error)
                    ).apply()
                    optionalFailure = FilterUpdatePolicy.accumulateRetryNeeded(optionalFailure, baseCacheReady)
                    android.util.Log.w(
                        "Guardian",
                        "Selected community filter refresh failed: ${SafeFailureSummary.codeFor(error)}"
                    )
                }
            }
            if (FilterUpdatePolicy.shouldClearBaseError(baseUpdateDue, baseUpdateSucceeded)) {
                prefs.edit().remove(FilterListManager.KEY_LAST_ERROR).apply()
            }

            val securityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            val securityCacheReady = FilterListManager.hasCachedSecurityList(applicationContext)
            if (securityEnabled &&
                (forceRefresh || FilterUpdatePolicy.isDue(
                    securityCacheReady,
                    FilterListManager.lastSecurityUpdatedAt(applicationContext), interval, now
                ))) {
                try {
                    FilterListManager.updateSecurity(applicationContext)
                    prefs.edit().remove(FilterListManager.KEY_SECURITY_LAST_ERROR).apply()
                } catch (e: Exception) {
                    optionalFailure = FilterUpdatePolicy.accumulateRetryNeeded(
                        optionalFailure,
                        securityCacheReady,
                        prefs.getBoolean("security_filter_user_choice_v1", false)
                    )
                    val editor = prefs.edit().putString(
                        FilterListManager.KEY_SECURITY_LAST_ERROR,
                        SafeFailureSummary.codeFor(e)
                    )
                    if (FilterUpdatePolicy.shouldDisableOptionalFilter(
                            securityEnabled,
                            securityCacheReady,
                            prefs.getBoolean("security_filter_user_choice_v1", false)
                        )) {
                        editor.putBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                    }
                    editor.apply()
                }
            }
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
            val androidAdsCacheReady = FilterListManager.hasCachedAndroidAdsList(applicationContext)
            if (androidAdsEnabled &&
                (forceRefresh || FilterUpdatePolicy.isDue(
                    androidAdsCacheReady,
                    FilterListManager.lastAndroidAdsUpdatedAt(applicationContext), interval, now
                ))) {
                try {
                    FilterListManager.updateAndroidAds(applicationContext)
                    prefs.edit().remove(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR).apply()
                } catch (e: Exception) {
                    optionalFailure = FilterUpdatePolicy.accumulateRetryNeeded(
                        optionalFailure,
                        androidAdsCacheReady,
                        prefs.getBoolean("android_ads_filter_user_choice_v1", false)
                    )
                    val editor = prefs.edit().putString(
                        FilterListManager.KEY_ANDROID_ADS_LAST_ERROR,
                        SafeFailureSummary.codeFor(e)
                    )
                    if (FilterUpdatePolicy.shouldDisableOptionalFilter(
                            androidAdsEnabled,
                            androidAdsCacheReady,
                            prefs.getBoolean("android_ads_filter_user_choice_v1", false)
                        )) {
                        editor.putBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, false)
                    }
                    editor.apply()
                }
            }

            val active = ProtectionState.isActive(
                prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                GuardianVpnService.isTunnelActive()
            )
            if (active) {
                applicationContext.startService(
                    Intent(applicationContext, GuardianVpnService::class.java)
                        .setAction(GuardianVpnService.ACTION_RELOAD_RULES)
                )
            }
            applicationContext.sendBroadcast(
                Intent(ACTION_FILTERS_CHANGED).setPackage(applicationContext.packageName)
            )
            if (optionalFailure) Result.retry() else Result.success()
        } catch (e: Exception) {
            android.util.Log.e("Guardian", "Scheduled filter update failed: ${SafeFailureSummary.codeFor(e)}; causeTypes=${SafeFailureSummary.diagnosticTypeChain(e)}")
            if (guardianBaseUpdated && ProtectionState.isActive(
                prefs.getBoolean(GuardianVpnService.KEY_ACTIVE, false),
                GuardianVpnService.isTunnelActive()
            )) {
                applicationContext.startService(
                    Intent(applicationContext, GuardianVpnService::class.java)
                        .setAction(GuardianVpnService.ACTION_RELOAD_RULES)
                )
            }
            prefs.edit().putString(
                FilterListManager.KEY_LAST_ERROR,
                SafeFailureSummary.codeFor(e)
            ).apply()
            applicationContext.sendBroadcast(
                Intent(ACTION_FILTERS_CHANGED).setPackage(applicationContext.packageName)
            )
            Result.retry()
        }
    }

    companion object {
        const val KEY_FORCE_REFRESH = "force_filter_refresh"
        const val ACTION_FILTERS_CHANGED = "com.guardian.adblock.FILTERS_CHANGED"
    }
}

/** Pure per-source refresh policy, also used to verify retry behavior. */
internal object FilterUpdatePolicy {
    /** Keep an explicitly selected optional source enabled while its first trusted cache is fetched. */
    fun shouldDisableOptionalFilter(
        wasEnabled: Boolean,
        hadValidCache: Boolean,
        userExplicitlySelected: Boolean = false
    ): Boolean = wasEnabled && !hadValidCache && !userExplicitlySelected

    /** Retry an optional-source failure only when a trusted cached generation can be preserved. */
    fun shouldRetryFailedUpdate(
        hadValidCache: Boolean,
        userExplicitlySelected: Boolean = false
    ): Boolean = hadValidCache || userExplicitlySelected

    /** Keep retry requests from independent optional sources cumulative. */
    fun accumulateRetryNeeded(
        retryAlreadyNeeded: Boolean,
        sourceFailedWithCache: Boolean,
        userExplicitlySelected: Boolean = false
    ): Boolean = retryAlreadyNeeded ||
        shouldRetryFailedUpdate(sourceFailedWithCache, userExplicitlySelected)

    /** Preserve the last failure until a due refresh actually succeeds. */
    fun shouldClearBaseError(updateWasDue: Boolean, updateSucceeded: Boolean): Boolean =
        updateWasDue && updateSucceeded

    fun isDue(hasValidCache: Boolean, lastUpdatedAt: Long, intervalMs: Long, now: Long): Boolean {
        if (!hasValidCache || lastUpdatedAt <= 0L) return true
        val interval = FilterUpdateScheduler.normalizeInterval(intervalMs)
        return now >= lastUpdatedAt && now - lastUpdatedAt >= interval
    }
}
