package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterUpdatePolicyTest {
    @Test fun explicitOptionalFilterChoiceStaysEnabledWhenInitialDownloadFails() {
        assertFalse(FilterUpdatePolicy.shouldDisableOptionalFilter(
            wasEnabled = true,
            hadValidCache = false,
            userExplicitlySelected = true
        ))
    }

    @Test fun implicitOptionalFilterCanFailClosedWhenNoTrustedCacheExists() {
        assertTrue(FilterUpdatePolicy.shouldDisableOptionalFilter(
            wasEnabled = true,
            hadValidCache = false,
            userExplicitlySelected = false
        ))
    }

    @Test fun explicitlySelectedOptionalFilterRetriesItsFirstFailedDownload() {
        assertTrue(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceFailedWithCache = false,
            userExplicitlySelected = true
        ))
    }

    @Test fun implicitOptionalFilterWithoutCacheDoesNotRetryAfterFailClosed() {
        assertFalse(FilterUpdatePolicy.accumulateRetryNeeded(
            retryAlreadyNeeded = false,
            sourceFailedWithCache = false,
            userExplicitlySelected = false
        ))
    }

    @Test fun validCachedOptionalFilterIsNeverDisabledByRefreshFailure() {
        assertFalse(FilterUpdatePolicy.shouldDisableOptionalFilter(
            wasEnabled = true,
            hadValidCache = true,
            userExplicitlySelected = false
        ))
    }

    @Test fun disabledOptionalFilterRemainsDisabledAfterRefreshFailure() {
        assertFalse(FilterUpdatePolicy.shouldDisableOptionalFilter(
            wasEnabled = false,
            hadValidCache = false,
            userExplicitlySelected = true
        ))
    }
}
