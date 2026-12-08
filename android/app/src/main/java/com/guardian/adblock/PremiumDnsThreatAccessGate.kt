package com.guardian.adblock

import android.content.Context
import android.os.SystemClock

/**
 * A short-lived entitlement decision cache. The verifier callback runs outside
 * the cache lock so license save/clear cannot deadlock while invalidating it.
 */
internal class PremiumEntitlementAccessCache(
    private val ttlMs: Long = 5_000L
) {
    private val lock = Any()
    private var generation = 0L
    private var cachedAccess: Boolean? = null
    private var checkedAtElapsedMs = 0L

    init {
        require(ttlMs > 0L)
    }

    fun getOrCompute(nowElapsedMs: Long, compute: () -> Boolean): Boolean {
        while (true) {
            val expectedGeneration = synchronized(lock) {
                val cached = cachedAccess
                if (cached != null &&
                    nowElapsedMs >= checkedAtElapsedMs &&
                    nowElapsedMs - checkedAtElapsedMs < ttlMs
                ) {
                    return cached
                }
                generation
            }

            val decision = compute()
            val stored = synchronized(lock) {
                if (generation != expectedGeneration) {
                    false
                } else {
                    cachedAccess = decision
                    checkedAtElapsedMs = nowElapsedMs
                    true
                }
            }
            if (stored) return decision
        }
    }

    fun invalidate() {
        synchronized(lock) {
            generation += 1L
            cachedAccess = null
            checkedAtElapsedMs = 0L
        }
    }
}

/**
 * Gates Premium DNS threat analysis with the same signed, device-bound
 * entitlement used by the Premium UI. Release builds fail closed.
 */
internal object PremiumDnsThreatAccessGate {
    private val cache = PremiumEntitlementAccessCache()

    fun hasAccess(context: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        return cache.getOrCompute(SystemClock.elapsedRealtime()) {
            PremiumFeatureAccessPolicy.canAccess(
                verifiedEntitlement = LicenseEntitlementStore.current(context) != null,
                developmentPreview = false
            )
        }
    }

    fun invalidate() = cache.invalidate()
}
