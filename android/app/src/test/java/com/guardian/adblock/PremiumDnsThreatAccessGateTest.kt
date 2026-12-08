package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDnsThreatAccessGateTest {
    @Test fun reusesDecisionWithinFiveSecondCacheWindow() {
        val cache = PremiumEntitlementAccessCache()
        var evaluations = 0

        assertTrue(cache.getOrCompute(1_000L) { evaluations++; true })
        assertTrue(cache.getOrCompute(5_999L) { evaluations++; false })
        assertTrue(evaluations == 1)
    }

    @Test fun rechecksEntitlementAtCacheExpiry() {
        val cache = PremiumEntitlementAccessCache()
        var entitled = true

        assertTrue(cache.getOrCompute(10_000L) { entitled })
        entitled = false
        assertFalse(cache.getOrCompute(15_000L) { entitled })
    }

    @Test fun invalidationImmediatelyRechecksEntitlement() {
        val cache = PremiumEntitlementAccessCache()
        var entitled = true

        assertTrue(cache.getOrCompute(20_000L) { entitled })
        entitled = false
        cache.invalidate()
        assertFalse(cache.getOrCompute(20_001L) { entitled })
    }

    @Test fun elapsedRealtimeRegressionDoesNotReuseCachedDecision() {
        val cache = PremiumEntitlementAccessCache()

        assertTrue(cache.getOrCompute(30_000L) { true })
        assertFalse(cache.getOrCompute(29_999L) { false })
    }
}
