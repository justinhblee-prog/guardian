package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
