package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalFilterDeliveryPolicyTest {
    @Test
    fun onlyPinnedOptionalSourcesCanFallbackWhenTheirSignedManifestIsAbsent() {
        assertTrue(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("security", true))
        assertTrue(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("android_ads", true))
        assertFalse(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("adguard", true))
        assertFalse(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("oisd_big", true))
        assertFalse(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("guardian_base", true))
        assertFalse(OptionalFilterDeliveryPolicy.shouldFallbackToPinnedUpstream("android_ads", false))
    }
}
