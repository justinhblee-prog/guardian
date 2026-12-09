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
        assertEquals("light", decision?.profile?.key)
    }

    @Test fun unmeteredNetworkSelectsBalancedProfile() {
        val decision = PremiumProfileAutomationPolicy.decisionForNetwork(false)
        assertNotNull(decision)
        assertEquals("balanced", decision?.profile?.key)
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
        assertEquals("balanced", PremiumProfileAutomationPolicy.decisionForNetwork(metered)?.profile?.key)
    }

    @Test fun vpnUnderlyingCellularWithoutNotMeteredSelectsLightProfile() {
        val metered = PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = true,
            hasNotMeteredCapability = false
        )
        assertEquals(true, metered)
        assertEquals("light", PremiumProfileAutomationPolicy.decisionForNetwork(metered)?.profile?.key)
    }

    @Test fun unvalidatedPhysicalNetworkDoesNotSwitchProfile() {
        assertNull(PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = false,
            hasNotMeteredCapability = false
        ))
    }

    @Test fun unknownMeteringClassificationNeverChangesProfile() {
        assertNull(PremiumProfileAutomationPolicy.meteredFromNetworkCapabilities(
            hasInternet = true,
            isValidated = true,
            hasNotMeteredCapability = null
        ))
    }

    @Test fun disabledAutomationNeverChangesTheSelectedProfile() {
        assertNull(PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = false, isMetered = true))
        assertNull(PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = false, isMetered = false))
    }

    @Test fun enabledAutomationUsesTheCurrentNetworkClassification() {
        assertEquals(
            "light",
            PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = true, isMetered = true)?.profile?.key
        )
        assertEquals(
            "balanced",
            PremiumProfileAutomationPolicy.decisionForNetwork(automationEnabled = true, isMetered = false)?.profile?.key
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

    @Test fun networkAutomationRequiresEntitlementAndCanRunAlongsideBatteryAutomation() {
        assertTrue(PremiumProfileAutomationPolicy.shouldMonitorNetworkAutomation(true, true))
        assertFalse(PremiumProfileAutomationPolicy.shouldMonitorNetworkAutomation(true, false))
        assertFalse(PremiumProfileAutomationPolicy.shouldMonitorNetworkAutomation(false, true))
    }

    @Test fun batteryAndNetworkAutomationCanBothRemainEnabled() {
        assertTrue(PremiumProfileAutomationPolicy.shouldMonitorNetworkAutomation(
            networkAutomationEnabled = true,
            entitled = true
        ))
    }

    @Test fun manualProfileSelectionDependsOnNetworkAutomationOnly() {
        assertTrue(PremiumProfileAutomationPolicy.canManuallySelectProfile(networkAutomationEnabled = false))
        assertFalse(PremiumProfileAutomationPolicy.canManuallySelectProfile(networkAutomationEnabled = true))
        // Battery automation remains independent and does not lock the manual selector.
        assertTrue(PremiumProfileAutomationPolicy.canManuallySelectProfile(networkAutomationEnabled = false))
    }

    @Test fun batteryLowPowerTakesPrecedenceOverMeteredNetwork() {
        assertEquals(
            "light",
            PremiumProfileAutomationPolicy.resolveAutomaticProfile(
                batteryAutomationEnabled = true,
                batteryPercent = 15,
                charging = false,
                powerSaveMode = false,
                networkAutomationEnabled = true,
                isMetered = false
            )?.key
        )
    }

    @Test fun chargingBatteryProfileTakesPrecedenceOverNetworkPlan() {
        assertEquals(
            "strict",
            PremiumProfileAutomationPolicy.resolveAutomaticProfile(
                batteryAutomationEnabled = true,
                batteryPercent = 80,
                charging = true,
                powerSaveMode = false,
                networkAutomationEnabled = true,
                isMetered = true
            )?.key
        )
    }

    @Test fun networkPlanStillSelectsLightWhenBatteryAutomationIsEnabledButNotOverriding() {
        assertEquals(
            "light",
            PremiumProfileAutomationPolicy.resolveAutomaticProfile(
                batteryAutomationEnabled = true,
                batteryPercent = 80,
                charging = false,
                powerSaveMode = false,
                networkAutomationEnabled = true,
                isMetered = true
            )?.key
        )
    }

    @Test fun batteryAutomationWorksWithoutNetworkAutomation() {
        assertEquals(
            "balanced",
            PremiumProfileAutomationPolicy.resolveAutomaticProfile(
                batteryAutomationEnabled = true,
                batteryPercent = 80,
                charging = false,
                powerSaveMode = false,
                networkAutomationEnabled = false,
                isMetered = null
            )?.key
        )
    }

    @Test fun manualProfileIsNotOverriddenWhenBothAutomationsAreDisabled() {
        assertNull(PremiumProfileAutomationPolicy.resolveAutomaticProfile(
            batteryAutomationEnabled = false,
            batteryPercent = 80,
            charging = false,
            powerSaveMode = false,
            networkAutomationEnabled = false,
            isMetered = true
        ))
    }

    @Test fun explicitOptionalFilterChoicesSurviveAutomaticProfileChanges() {
        assertFalse(OptionalFilterProfilePolicy.resolve(true, false, true))
        assertTrue(OptionalFilterProfilePolicy.resolve(false, true, true))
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
