package com.guardian.adblock

/**
 * Controls the foreground fallback throttle after an app update.
 *
 * Recovery-pending is deliberately not an input: the package-replacement
 * receiver can mark recovery pending even when Android never starts the VPN
 * service. The Activity must still be able to retry when it resumes.
 */
internal object ProtectionForegroundRestoreRetryPolicy {
    const val RETRY_INTERVAL_MS = 15_000L

    fun shouldRetry(nowMillis: Long, lastAttemptMillis: Long): Boolean =
        nowMillis - lastAttemptMillis >= RETRY_INTERVAL_MS
}
