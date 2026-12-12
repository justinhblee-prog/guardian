package com.guardian.adblock

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import java.util.Calendar

/**
 * First-run cache population is mandatory even when recurring updates are disabled.
 * The opt-in flag controls only scheduled refreshes, never the initial protection setup.
 */
internal object FilterStartupPolicy {
    fun shouldRefresh(
        mainCacheMissing: Boolean,
        securityCacheMissing: Boolean,
        securityEnabled: Boolean,
        androidAdsCacheMissing: Boolean,
        androidAdsEnabled: Boolean,
        scheduledRefreshDue: Boolean
    ): Boolean =
        mainCacheMissing ||
            (securityEnabled && securityCacheMissing) ||
            (androidAdsEnabled && androidAdsCacheMissing) ||
            scheduledRefreshDue
}

/** Keeps one persistent periodic refresh request aligned with the user's settings. */
object FilterUpdateScheduler {
    const val UNIQUE_WORK_NAME = "guardian_periodic_filter_update"
    const val DEFAULT_INTERVAL_MS = 24L * 60L * 60L * 1000L
    const val KEY_UPDATE_HOUR = "filter_auto_update_hour_v1"
    const val KEY_UPDATE_MINUTE = "filter_auto_update_minute_v1"
    const val MIN_INTERVAL_MS = 15L * 60L * 1000L
    internal fun normalizeInterval(intervalMs: Long): Long = intervalMs.coerceAtLeast(MIN_INTERVAL_MS)

    /**
     * Start the daily automatic refresh at the user-selected local time (05:00 by default).
     * WorkManager is inexact: Doze, battery restrictions, and network availability
     * may defer execution, but the scheduled window begins at 05:00.
     */
    internal fun initialDelayMs(
        nowMillis: Long = System.currentTimeMillis(),
        hourOfDay: Int = 5,
        minuteOfHour: Int = 0
    ): Long {
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val nextRun = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, hourOfDay.coerceIn(0, 23))
            set(Calendar.MINUTE, minuteOfHour.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMillis) add(Calendar.DAY_OF_YEAR, 1)
        }
        return (nextRun.timeInMillis - nowMillis).coerceAtLeast(0L)
    }

    /** Preserve any supported interval in the settings spinner; use the daily default only for unknown values. */
    internal fun selectionIndex(intervalMs: Long, supportedIntervals: List<Long>, defaultIndex: Int): Int {
        val index = supportedIntervals.indexOf(intervalMs)
        return if (index >= 0) index else defaultIndex.coerceIn(0, (supportedIntervals.size - 1).coerceAtLeast(0))
    }

    /** Force a one-shot refresh after an automatic profile switch, even when periodic updates are disabled. */
    fun refreshNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<FilterUpdateWorker>()
            .setInputData(workDataOf(FilterUpdateWorker.KEY_FORCE_REFRESH to true))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30L,
                TimeUnit.SECONDS
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "guardian_context_filter_refresh",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun sync(context: Context) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(FilterListManager.KEY_AUTO_UPDATE, true)) {
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        // Run once per day; each source still applies its own freshness check.
        val interval = DEFAULT_INTERVAL_MS
        val scheduledHour = prefs.getInt(KEY_UPDATE_HOUR, 5).coerceIn(0, 23)
        val scheduledMinute = prefs.getInt(KEY_UPDATE_MINUTE, 0).coerceIn(0, 59)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<FilterUpdateWorker>(interval, TimeUnit.MILLISECONDS)
            .setInitialDelay(initialDelayMs(hourOfDay = scheduledHour, minuteOfHour = scheduledMinute), TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30L,
                TimeUnit.SECONDS
            )
            .build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
