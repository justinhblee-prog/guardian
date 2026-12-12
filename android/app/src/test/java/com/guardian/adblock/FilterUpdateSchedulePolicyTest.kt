package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterUpdateSchedulePolicyTest {
    @Test fun firstRunFilterSetupRunsEvenWhenAutomaticUpdatesAreDisabled() {
        assertTrue(
            FilterStartupPolicy.shouldRefresh(
                mainCacheMissing = true,
                securityCacheMissing = true,
                securityEnabled = true,
                androidAdsCacheMissing = true,
                androidAdsEnabled = true,
                scheduledRefreshDue = false
            )
        )
    }

    @Test fun missingEnabledOptionalFilterIsFetchedWithoutRecurringUpdates() {
        assertTrue(
            FilterStartupPolicy.shouldRefresh(
                mainCacheMissing = false,
                securityCacheMissing = true,
                securityEnabled = true,
                androidAdsCacheMissing = false,
                androidAdsEnabled = true,
                scheduledRefreshDue = false
            )
        )
    }

    @Test fun disabledOptionalFilterDoesNotBlockReadyStartup() {
        assertFalse(
            FilterStartupPolicy.shouldRefresh(
                mainCacheMissing = false,
                securityCacheMissing = true,
                securityEnabled = false,
                androidAdsCacheMissing = true,
                androidAdsEnabled = false,
                scheduledRefreshDue = false
            )
        )
    }

    @Test fun scheduledRefreshStillRequiresItsExplicitDueSignal() {
        assertTrue(
            FilterStartupPolicy.shouldRefresh(
                mainCacheMissing = false,
                securityCacheMissing = false,
                securityEnabled = true,
                androidAdsCacheMissing = false,
                androidAdsEnabled = true,
                scheduledRefreshDue = true
            )
        )
    }

    @Test fun enabledOptionalFilterIsNeverAutomaticallyDisabledAfterDownloadFailure() {
        // Failed refreshes must not overwrite the user's enabled preference.
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(false, sourceWasEnabled = true))
        assertFalse(FilterUpdatePolicy.accumulateRetryNeeded(false, sourceWasEnabled = false))
    }

    @Test fun enabledOptionalFilterRetriesEvenBeforeItsFirstTrustedCacheExists() {
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(false, sourceWasEnabled = true))
    }

    @Test fun retryRequestsAccumulateAcrossIndependentOptionalSources() {
        assertFalse(FilterUpdatePolicy.accumulateRetryNeeded(false, false))
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(false, true))
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(true, false))
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(true, true))
    }

    @Test fun preservesSupportedSixHourAndDailyIntervals() {
        assertEquals(6L * 60L * 60L * 1000L, FilterUpdateScheduler.normalizeInterval(6L * 60L * 60L * 1000L))
        assertEquals(FilterUpdateScheduler.DEFAULT_INTERVAL_MS, FilterUpdateScheduler.normalizeInterval(FilterUpdateScheduler.DEFAULT_INTERVAL_MS))
    }

    @Test fun periodicFirstRunTargetsFiveAmLocalTimeBeforeTheWindow() {
        val beforeWindow = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 4, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        assertEquals(30L * 60L * 1000L, FilterUpdateScheduler.initialDelayMs(beforeWindow.timeInMillis))
    }

    @Test fun periodicFirstRunTargetsUserSelectedTimeBeforeTheWindow() {
        val beforeWindow = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 4, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        assertEquals(
            2L * 60L * 60L * 1000L + 30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(beforeWindow.timeInMillis, hourOfDay = 7, minuteOfHour = 0)
        )
    }

    @Test fun periodicFirstRunTargetsNextDayWhenSelectedTimeHasPassed() {
        val afterWindow = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 7, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        assertEquals(
            23L * 60L * 60L * 1000L + 30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(afterWindow.timeInMillis, hourOfDay = 7, minuteOfHour = 0)
        )
    }

    @Test fun selectedMinutesAreHonoredAndInvalidTimesAreClamped() {
        val beforeWindow = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 4, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        assertEquals(
            30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(beforeWindow.timeInMillis, hourOfDay = 4, minuteOfHour = 60)
        )
        assertEquals(
            23L * 60L * 60L * 1000L + 30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(beforeWindow.timeInMillis, hourOfDay = -1, minuteOfHour = -1)
        )
    }

    @Test fun periodicFirstRunTargetsNextDayAfterFiveAm() {
        val afterWindow = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 5, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        assertEquals(
            23L * 60L * 60L * 1000L + 30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(afterWindow.timeInMillis)
        )
    }

    @Test fun clampsInvalidOrTooShortIntervalsToWorkManagerMinimum() {
        assertEquals(FilterUpdateScheduler.MIN_INTERVAL_MS, FilterUpdateScheduler.normalizeInterval(0L))
        assertEquals(FilterUpdateScheduler.MIN_INTERVAL_MS, FilterUpdateScheduler.normalizeInterval(60_000L))
    }

    @Test fun settingsSpinnerPreservesSixAndTwelveHourChoices() {
        val intervals = listOf(6L, 12L, 24L, 168L).map { it * 60L * 60L * 1000L }
        assertEquals(0, FilterUpdateScheduler.selectionIndex(intervals[0], intervals, 2))
        assertEquals(1, FilterUpdateScheduler.selectionIndex(intervals[1], intervals, 2))
        assertEquals(2, FilterUpdateScheduler.selectionIndex(intervals[2], intervals, 2))
        assertEquals(3, FilterUpdateScheduler.selectionIndex(intervals[3], intervals, 2))
    }

    @Test fun settingsSpinnerFallsBackToDailyForUnknownInterval() {
        val intervals = listOf(6L, 12L, 24L, 168L).map { it * 60L * 60L * 1000L }
        assertEquals(2, FilterUpdateScheduler.selectionIndex(123L, intervals, 2))
    }

    @Test fun clearsBaseErrorOnlyAfterASuccessfulDueRefresh() {
        assertFalse(FilterUpdatePolicy.shouldClearBaseError(updateWasDue = false, updateSucceeded = false))
        assertFalse(FilterUpdatePolicy.shouldClearBaseError(updateWasDue = false, updateSucceeded = true))
        assertFalse(FilterUpdatePolicy.shouldClearBaseError(updateWasDue = true, updateSucceeded = false))
        assertTrue(FilterUpdatePolicy.shouldClearBaseError(updateWasDue = true, updateSucceeded = true))
    }

    @Test fun missingOrInvalidCacheIsAlwaysDue() {
        assertTrue(FilterUpdatePolicy.isDue(false, 0L, 6L * 60L * 60L * 1000L, 100_000L))
        assertTrue(FilterUpdatePolicy.isDue(true, 0L, 6L * 60L * 60L * 1000L, 100_000L))
    }

    @Test fun freshCacheIsNotDownloadedAgainDuringRetry() {
        val interval = 6L * 60L * 60L * 1000L
        val updatedAt = 1_000_000L
        assertFalse(FilterUpdatePolicy.isDue(true, updatedAt, interval, updatedAt + 30_000L))
    }

    @Test fun staleCacheIsRefreshedAtItsOwnInterval() {
        val interval = 6L * 60L * 60L * 1000L
        val updatedAt = 1_000_000L
        assertTrue(FilterUpdatePolicy.isDue(true, updatedAt, interval, updatedAt + interval))
    }

    @Test fun futureTimestampDoesNotCauseImmediateRedownloadLoop() {
        assertFalse(FilterUpdatePolicy.isDue(true, 200_000L, 6L * 60L * 60L * 1000L, 100_000L))
    }

    @Test fun invalidIntervalUsesWorkManagerMinimum() {
        assertFalse(FilterUpdatePolicy.isDue(true, 100_000L, 0L, 100_000L + FilterUpdateScheduler.MIN_INTERVAL_MS - 1L))
        assertTrue(FilterUpdatePolicy.isDue(true, 100_000L, 0L, 100_000L + FilterUpdateScheduler.MIN_INTERVAL_MS))
    }
}
