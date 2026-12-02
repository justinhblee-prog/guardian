package com.guardian.adblock

import org.junit.Assert.*
import org.junit.Test

class VpnRestoreRetryPolicyTest {
    @Test fun retriesOnlyForAnUnestablishedTunnelWithCurrentRestoreIntent() {
        assertTrue(VpnRestoreRetryPolicy.shouldRetry(false, true, true, 0))
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(true, true, true, 0))
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(false, false, true, 0))
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(false, true, false, 0))
    }

    @Test fun neverExceedsThreeRetries() {
        assertTrue(VpnRestoreRetryPolicy.shouldRetry(false, true, true, 2))
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(false, true, true, 3))
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(false, true, true, -1))
    }

    @Test fun explicitStopInvalidatesTheNextRestoreRetry() {
        val gate = VpnStartCancellationGate()
        val generation = gate.onStartRequested()
        assertTrue(VpnRestoreRetryPolicy.shouldRetry(false, true, gate.isCurrent(generation), 0))

        gate.cancel()

        // The persisted flag may not yet be observed as false by this worker.
        // Generation cancellation alone must prevent another establish attempt.
        assertFalse(VpnRestoreRetryPolicy.shouldRetry(false, true, gate.isCurrent(generation), 1))
    }

    @Test fun cancelledOrSupersededStartDoesNotPublishAnEstablishFailure() {
        assertTrue(VpnRestoreRetryPolicy.shouldReportEstablishFailure(false, false, true))
        assertFalse(VpnRestoreRetryPolicy.shouldReportEstablishFailure(false, true, true))
        assertFalse(VpnRestoreRetryPolicy.shouldReportEstablishFailure(false, false, false))
        assertFalse(VpnRestoreRetryPolicy.shouldReportEstablishFailure(true, false, true))
    }
}
