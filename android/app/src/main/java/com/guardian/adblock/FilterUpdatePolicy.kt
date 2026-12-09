package com.guardian.adblock

/**
 * Pure decisions for filter refresh recovery.
 *
 * Keep the last trusted cache when an update fails. A missing cache must be
 * populated before protection can be considered ready; stale caches can be
 * retried without discarding the previously verified generation.
 */
internal object FilterUpdatePolicy {
    fun shouldDisableOptionalFilter(wasEnabled: Boolean, hadValidCache: Boolean): Boolean =
        wasEnabled && !hadValidCache

    fun shouldRetryFailedUpdate(hadValidCache: Boolean): Boolean = hadValidCache

    fun accumulateRetryNeeded(currentRetryNeeded: Boolean, sourceNeedsRetry: Boolean): Boolean =
        currentRetryNeeded || sourceNeedsRetry

    fun shouldClearBaseError(updateWasDue: Boolean, updateSucceeded: Boolean): Boolean =
        updateWasDue && updateSucceeded

    fun isDue(
        hasValidCache: Boolean,
        lastUpdatedAt: Long,
        intervalMs: Long,
        now: Long
    ): Boolean {
        if (!hasValidCache || lastUpdatedAt <= 0L) return true
        if (now < lastUpdatedAt) return false
        val effectiveInterval = intervalMs.coerceAtLeast(FilterUpdateScheduler.MIN_INTERVAL_MS)
        return now - lastUpdatedAt >= effectiveInterval
    }
}
