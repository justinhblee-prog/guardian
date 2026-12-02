package com.guardian.adblock

import android.content.Context
import android.os.SystemClock

/**
 * Keeps premium DNS threat analysis behind the same signed entitlement used by
 * the Premium UI. Signature verification is cached briefly, never performed for
 * every DNS request. License save/clear operations invalidate this cache.
 */
internal object PremiumDnsThreatAccessGate {
    private const val CACHE_TTL_MS = 5_000L
    private val lock = Any()
    @Volatile private var cachedAccess: Boolean? = null
    @Volatile private var checkedAtElapsedMs: Long = 0L

    fun hasAccess(context: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        val now = SystemClock.elapsedRealtime()
        val cached = cachedAccess
        if (cached != null && now - checkedAtElapsedMs in 0 until CACHE_TTL_MS) {
            return cached
        }
        return synchronized(lock) {
            val checkedNow = SystemClock.elapsedRealtime()
            val current = cachedAccess
            if (current != null && checkedNow - checkedAtElapsedMs in 0 until CACHE_TTL_MS) {
                current
            } else {
                val entitled = PremiumFeatureAccessPolicy.canAccess(
                    verifiedEntitlement = LicenseEntitlementStore.current(context) != null,
                    developmentPreview = false
                )
                checkedAtElapsedMs = checkedNow
                cachedAccess = entitled
                entitled
            }
        }
    }

    fun invalidate() {
        synchronized(lock) {
            cachedAccess = null
            checkedAtElapsedMs = 0L
        }
    }
}
