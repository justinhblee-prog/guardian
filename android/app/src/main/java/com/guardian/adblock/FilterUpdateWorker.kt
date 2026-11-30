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
        if (!FilterUpdatePolicy.shouldRun(forceRefresh, prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true))) return Result.success()

        return try {
            val now = System.currentTimeMillis()
            val interval = FilterUpdateScheduler.normalizeInterval(
                prefs.getLong(FilterListManager.KEY_UPDATE_INTERVAL_MS, FilterUpdateScheduler.DEFAULT_INTERVAL_MS)
            )
            val selectedProfile = FilterListManager.selectedProfile(applicationContext)
            val cachedProfile = FilterListManager.cachedProfile(applicationContext)
            val baseCacheReady = FilterListManager.hasCachedList(applicationContext) &&
                selectedProfile.key == cachedProfile.key

            // A retry caused by an optional list failure must not download the
            // already successful base list again. Each source has its own age.
            val baseUpdateDue = FilterUpdatePolicy.isDue(
                baseCacheReady, FilterListManager.lastUpdatedAt(applicationContext), interval, now
            )
            var baseUpdateSucceeded = false
            if (baseUpdateDue) {
                FilterListManager.update(applicationContext)
                baseUpdateSucceeded = true
            }
            if (FilterUpdatePolicy.shouldClearBaseError(baseUpdateDue, baseUpdateSucceeded)) {
                prefs.edit().remove(FilterListManager.KEY_LAST_ERROR).apply()
            }

            var optionalFailure = false
            val securityEnabled = prefs.getBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
            val securityCacheReady = FilterListManager.hasCachedSecurityList(applicationContext)
            if (securityEnabled &&
                FilterUpdatePolicy.isDue(
                    securityCacheReady,
                    FilterListManager.lastSecurityUpdatedAt(applicationContext), interval, now
                )) {
                try {
                    FilterListManager.updateSecurity(applicationContext)
                    prefs.edit().remove(FilterListManager.KEY_SECURITY_LAST_ERROR).apply()
                } catch (e: Exception) {
                    optionalFailure = forceRefresh || securityCacheReady
                    val editor = prefs.edit().putString(
                        FilterListManager.KEY_SECURITY_LAST_ERROR,
                        SafeFailureSummary.codeFor(e)
                    )
                    if (FilterUpdatePolicy.shouldDisableOptionalFilter(securityEnabled, securityCacheReady, forceRefresh)) {
                        editor.putBoolean(FilterListManager.KEY_SECURITY_ENABLED, false)
                    }
                    editor.apply()
                }
            }
            val androidAdsEnabled = prefs.getBoolean(FilterListManager.KEY_ANDROID_ADS_ENABLED, true)
            val androidAdsCacheReady = FilterListManager.hasCachedAndroidAdsList(applicationContext)
            if (androidAdsEnabled &&
                FilterUpdatePolicy.isDue(
                    androidAdsCacheReady,
                    FilterListManager.lastAndroidAdsUpdatedAt(applicationContext), interval, now
                )) {
                try {
                    FilterListManager.updateAndroidAds(applicationContext)
                    prefs.edit().remove(FilterListManager.KEY_ANDROID_ADS_LAST_ERROR).apply()
                } catch (e: Exception) {
                    optionalFailure = optionalFailure || forceRefresh || androidAdsCacheReady
                    val editor = prefs.edit().putString(
                        FilterListManager.KEY_ANDROID_ADS_LAST_ERROR,
                        SafeFailureSummary.codeFor(e)
                    )
                    if (FilterUpdatePolicy.shouldDisableOptionalFilter(androidAdsEnabled, androidAdsCacheReady, forceRefresh)) {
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
            if (optionalFailure && FilterUpdatePolicy.shouldRetry(forceRefresh, runAttemptCount, MAX_PROFILE_REFRESH_ATTEMPTS)) Result.retry()
            else if (optionalFailure) Result.failure()
            else Result.success()
        } catch (e: Exception) {
            android.util.Log.e("Guardian", "Scheduled filter update failed: ${SafeFailureSummary.codeFor(e)}; causeTypes=${SafeFailureSummary.diagnosticTypeChain(e)}")
            prefs.edit().putString(
                FilterListManager.KEY_LAST_ERROR,
                SafeFailureSummary.codeFor(e)
            ).apply()
            applicationContext.sendBroadcast(
                Intent(ACTION_FILTERS_CHANGED).setPackage(applicationContext.packageName)
            )
            if (FilterUpdatePolicy.shouldRetry(forceRefresh, runAttemptCount, MAX_PROFILE_REFRESH_ATTEMPTS)) Result.retry()
            else Result.failure()
        }
    }

    companion object {
        const val ACTION_FILTERS_CHANGED = "com.guardian.adblock.FILTERS_CHANGED"
        const val KEY_FORCE_REFRESH = "force_profile_refresh"
        private const val MAX_PROFILE_REFRESH_ATTEMPTS = 5
    }
}

/** Pure per-source refresh policy, also used to verify retry behavior. */
internal object FilterUpdatePolicy {
    fun shouldRun(forceRefresh: Boolean, automaticUpdatesEnabled: Boolean): Boolean =
        forceRefresh || automaticUpdatesEnabled

    fun shouldRetry(forceRefresh: Boolean, runAttemptCount: Int, maxAttempts: Int): Boolean =
        !forceRefresh || runAttemptCount < (maxAttempts - 1).coerceAtLeast(0)

    /** Disable an optional source only when its first download failed and no trusted cache exists. */
    fun shouldDisableOptionalFilter(
        wasEnabled: Boolean,
        hadValidCache: Boolean,
        forceRefresh: Boolean = false
    ): Boolean = !forceRefresh && wasEnabled && !hadValidCache

    /** Preserve the last failure until a due refresh actually succeeds. */
    fun shouldClearBaseError(updateWasDue: Boolean, updateSucceeded: Boolean): Boolean =
        updateWasDue && updateSucceeded

    fun isDue(hasValidCache: Boolean, lastUpdatedAt: Long, intervalMs: Long, now: Long): Boolean {
        if (!hasValidCache || lastUpdatedAt <= 0L) return true
        val interval = FilterUpdateScheduler.normalizeInterval(intervalMs)
        return now >= lastUpdatedAt && now - lastUpdatedAt >= interval
    }
}
