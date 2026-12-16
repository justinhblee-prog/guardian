package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRemovalRecoveryPolicyTest {
    @Test fun restartsWhenProtectionWasRequestedButNoTunnelOrStartupRemains() {
        assertTrue(TaskRemovalRecoveryPolicy.shouldRestartService(
            restoreRequested = true,
            serviceStarting = false,
            tunnelRunning = false
        ))
    }

    @Test fun doesNotRestartAfterExplicitUserStop() {
        assertFalse(TaskRemovalRecoveryPolicy.shouldRestartService(
            restoreRequested = false,
            serviceStarting = false,
            tunnelRunning = false
        ))
    }

    @Test fun doesNotDuplicateAnExistingTunnel() {
        assertFalse(TaskRemovalRecoveryPolicy.shouldRestartService(
            restoreRequested = true,
            serviceStarting = false,
            tunnelRunning = true
        ))
    }

    @Test fun doesNotDuplicateAnInFlightStartup() {
        assertFalse(TaskRemovalRecoveryPolicy.shouldRestartService(
            restoreRequested = true,
            serviceStarting = true,
            tunnelRunning = false
        ))
    }

    @Test fun requestsExitCheckWheneverProtectionRestoreIntentIsEnabled() {
        // Some tablet/window-manager close paths do not report isFinishing
        // during the Activity pause callback. Persisted user intent is decisive.
        assertTrue(ActivityExitProtectionPolicy.shouldRequestContinuityCheck(true))
        assertFalse(ActivityExitProtectionPolicy.shouldRequestContinuityCheck(false))
    }

    @Test fun restoresOnlyWhenUserIntentIsOnAndTunnelIsMissing() {
        assertTrue(ActivityExitProtectionPolicy.shouldRecoverTunnel(true, false))
        assertFalse(ActivityExitProtectionPolicy.shouldRecoverTunnel(false, false))
        assertFalse(ActivityExitProtectionPolicy.shouldRecoverTunnel(true, true))
    }
}
