package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun vpnUnderlyingWifiNotMeteredSelectsBalancedProfile() {
        val metered = PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = true,
            hasNotMeteredCapability = true
        )
        assertEquals(false, metered)
        assertEquals(PremiumSecurityProfile.BALANCED, PremiumProfileAutomationPolicy.decisionForNetwork(metered)?.profile)
    }

    @Test fun vpnUnderlyingCellularWithoutNotMeteredSelectsLightProfile() {
        val metered = PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = true,
            hasNotMeteredCapability = false
        )
        assertEquals(true, metered)
        assertEquals(PremiumSecurityProfile.LIGHT, PremiumProfileAutomationPolicy.decisionForNetwork(metered)?.profile)
    }

    @Test fun unvalidatedPhysicalNetworkDoesNotSwitchProfile() {
        assertNull(PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = false,
            hasNotMeteredCapability = false
        ))
    }

    @Test fun disabledAutomationNeverChangesTheSelectedProfile() {
        assertNull(PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = false, isMetered = true))
        assertNull(PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = false, isMetered = false))
    }

    @Test fun enabledAutomationUsesTheCurrentNetworkClassification() {
        assertEquals(
            PremiumSecurityProfile.LIGHT,
            PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = true, isMetered = true)?.profile
        )
        assertEquals(
            PremiumSecurityProfile.BALANCED,
            PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = true, isMetered = false)?.profile
        )
    }


    @Test fun repeatedNetworkEventsForTheSameTargetKeepAnInFlightRefresh() {
        assertFalse(
            PremiumProfileAutomationPolicy.shouldReplaceRefreshWork(
                currentProfileKey = "1hosts_lite",
                targetProfileKey = "1hosts_lite",
                baselineEnabled = true
            )
        )
    }

    @Test fun aChangedTargetReplacesARefreshForThePreviousProfile() {
        assertTrue(
            PremiumProfileAutomationPolicy.shouldReplaceRefreshWork(
                currentProfileKey = "1hosts_lite",
                targetProfileKey = "adguard",
                baselineEnabled = true
            )
        )
    }

    @Test fun aMatchingProfileStillReappliesDisabledBaselineFilters() {
        assertTrue(
            PremiumProfileAutomationPolicy.shouldReplaceRefreshWork(
                currentProfileKey = "adguard",
                targetProfileKey = "adguard",
                baselineEnabled = false
            )
        )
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
