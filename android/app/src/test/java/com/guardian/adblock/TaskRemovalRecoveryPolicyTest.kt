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
}
