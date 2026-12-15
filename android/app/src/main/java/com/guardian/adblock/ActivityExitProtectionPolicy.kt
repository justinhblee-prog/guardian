package com.guardian.adblock

/**
 * Pure decisions shared by the Activity exit hook and VPN service recovery path.
 * A window close is not an explicit user request to disable protection.
 */
object ActivityExitProtectionPolicy {
    fun shouldRequestContinuityCheck(
        activityFinishing: Boolean,
        restoreRequested: Boolean
    ): Boolean = activityFinishing && restoreRequested

    fun shouldRecoverTunnel(
        restoreRequested: Boolean,
        tunnelRunning: Boolean
    ): Boolean = restoreRequested && !tunnelRunning
}
