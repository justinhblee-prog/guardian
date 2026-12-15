package com.guardian.adblock

/**
 * Decides whether removing the launcher task needs a foreground VPN service
 * restart. A live tunnel and an in-flight start must not be duplicated.
 */
internal object TaskRemovalRecoveryPolicy {
    fun shouldRestartService(
        restoreRequested: Boolean,
        serviceStarting: Boolean,
        tunnelRunning: Boolean
    ): Boolean = restoreRequested && !serviceStarting && !tunnelRunning
}
