package com.guardian.adblock

/**
 * Bounds VPN establish retries to an active persisted restore request and
 * the start generation that still owns the request.
 */
internal object VpnRestoreRetryPolicy {
    const val MAX_RETRIES = 3

    fun shouldRetry(
        tunnelEstablished: Boolean,
        restoreRequested: Boolean,
        startRequestCurrent: Boolean,
        retriesPerformed: Int
    ): Boolean =
        !tunnelEstablished &&
            restoreRequested &&
            startRequestCurrent &&
            retriesPerformed in 0 until MAX_RETRIES

    fun shouldReportEstablishFailure(
        tunnelEstablished: Boolean,
        retryCancelled: Boolean,
        startRequestCurrent: Boolean
    ): Boolean =
        !tunnelEstablished && !retryCancelled && startRequestCurrent
}
