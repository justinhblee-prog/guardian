package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionForegroundRestoreRetryPolicyTest {
    @Test fun allowsForegroundRetryWhenNoPreviousAttemptExists() {
        assertTrue(ProtectionForegroundRestoreRetryPolicy.shouldRetry(100_000L, 0L))
    }

    @Test fun preservesFifteenSecondRetryThrottle() {
        assertFalse(ProtectionForegroundRestoreRetryPolicy.shouldRetry(114_999L, 100_000L))
        assertTrue(ProtectionForegroundRestoreRetryPolicy.shouldRetry(115_000L, 100_000L))
        assertTrue(ProtectionForegroundRestoreRetryPolicy.shouldRetry(130_000L, 100_000L))
    }

    @Test fun retryDecisionDoesNotDependOnRecoveryPendingFlag() {
        // Recovery-pending is intentionally not part of this policy. A receiver
        // may set it even when the foreground service never reaches onStartCommand.
        assertTrue(ProtectionForegroundRestoreRetryPolicy.shouldRetry(116_000L, 100_000L))
    }
}
