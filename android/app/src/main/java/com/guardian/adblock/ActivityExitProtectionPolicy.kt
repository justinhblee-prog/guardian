package com.guardian.adblock

/**
 * Pure decisions shared by the Activity exit hook and VPN service recovery path.
 * A window close is not an explicit user request to disable protection.
 */
object ActivityExitProtectionPolicy {
    // Activity/window-manager close paths differ across Android launchers.
    // Any loss of foreground focus should re-assert the already-persisted VPN
    // intent; this action never creates intent when the user explicitly stopped.
    fun shouldRequestContinuityCheck(
        restoreRequested: Boolean
    ): Boolean = restoreRequested

    fun shouldRecoverTunnel(
        restoreRequested: Boolean,
        tunnelRunning: Boolean
    ): Boolean = restoreRequested && !tunnelRunning
}
