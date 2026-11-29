package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumProfileAutomationTest {
    @Test fun meteredNetworkSelectsLightProfile() {
        val decision = PremiumProfileAutomationPolicy.decisionForNetwork(true)
        assertNotNull(decision)
        assertEquals(PremiumSecurityProfile.LIGHT, decision?.profile)
    }

    @Test fun unmeteredNetworkSelectsBalancedProfile() {
        val decision = PremiumProfileAutomationPolicy.decisionForNetwork(false)
        assertNotNull(decision)
        assertEquals(PremiumSecurityProfile.BALANCED, decision?.profile)
    }

    @Test fun unknownNetworkNeverChangesTheSelectedProfile() {
        assertNull(PremiumProfileAutomationPolicy.decisionForNetwork(null))
    }

    @Test fun everyAutomaticDecisionPreservesBaselineSecurityFilters() {
        listOf(true, false).forEach { isMetered ->
            val decision = PremiumProfileAutomationPolicy.decisionForNetwork(isMetered)
            assertNotNull(decision)
            assertTrue(decision!!.keepThreatProtectionEnabled)
            assertTrue(decision.keepAndroidAppAdProtectionEnabled)
        }
    }
}
