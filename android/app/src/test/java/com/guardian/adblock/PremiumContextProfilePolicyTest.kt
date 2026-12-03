package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class PremiumContextProfilePolicyTest {
    @Test fun lowBatterySelectsLightProfile() {
        assertEquals("light", PremiumContextProfilePolicy.choose(20, false, false).key)
    }

    @Test fun powerSaverSelectsLightEvenWhenCharging() {
        assertEquals("light", PremiumContextProfilePolicy.choose(80, true, true).key)
    }

    @Test fun chargingSelectsStrictProfile() {
        assertEquals("strict", PremiumContextProfilePolicy.choose(80, true, false).key)
    }

    @Test fun normalUseSelectsBalancedProfile() {
        assertEquals("balanced", PremiumContextProfilePolicy.choose(80, false, false).key)
    }

    @Test fun batteryPercentageAboveThresholdDoesNotForceLight() {
        assertEquals("balanced", PremiumContextProfilePolicy.choose(21, false, false).key)
    }
}
