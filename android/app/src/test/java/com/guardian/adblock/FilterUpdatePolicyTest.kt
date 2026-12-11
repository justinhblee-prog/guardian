package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class FilterUpdatePolicyTest {
    @Test fun enabledOptionalFilterRetriesItsFirstDownloadAfterFailure() {
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceWasEnabled = true
        ))
    }

    @Test fun updateFailureDoesNotRequestRetryForDisabledOptionalFilter() {
        assertFalse(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceWasEnabled = false
        ))
    }

    @Test fun independentEnabledSourceFailuresAccumulateRetryRequirement() {
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = true,
            sourceWasEnabled = false
        ))
    }

    @Test fun defaultEnabledSecurityFilterRetriesUntilItsFirstTrustedCacheExists() {
        // Default-enabled security protection is still an enabled source even
        // before the user has explicitly changed its switch.
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceWasEnabled = true
        ))
    }

    @Test fun explicitlyEnabledAndroidAdsFilterRetriesUntilItsFirstTrustedCacheExists() {
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceWasEnabled = true
        ))
    }
    @Test fun automaticRefreshStartsAtFiveAmLocalTime() {
        val beforeWindow = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 11, 4, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(
            30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(beforeWindow.timeInMillis)
        )
    }

    @Test fun automaticRefreshAfterFiveAmTargetsTheNextDay() {
        val afterWindow = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 11, 5, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(
            23L * 60L * 60L * 1000L + 30L * 60L * 1000L,
            FilterUpdateScheduler.initialDelayMs(afterWindow.timeInMillis)
        )
    }

}
