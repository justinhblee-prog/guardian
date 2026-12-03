package com.guardian.adblock

import org.junit.Assert.*
import org.junit.Test

class PremiumSecurityProfilePolicyTest {
    @Test fun exposesThreeDistinctPresets() {
        assertEquals(3, PremiumSecurityProfilePolicy.profiles.size)
        assertEquals(3, PremiumSecurityProfilePolicy.profiles.map { it.key }.distinct().size)
    }

    @Test fun balancedPresetUsesRecommendedAdGuardAndAppAdsProtection() {
        val profile = PremiumSecurityProfilePolicy.find("balanced")
        assertEquals("adguard", profile.filterProfileKey)
        assertFalse(profile.securityFilterEnabled)
        assertTrue(profile.androidAdsFilterEnabled)
    }

    @Test fun strictPresetEnablesThreatAndAppAdsListsWithStrongDnsProfile() {
        val profile = PremiumSecurityProfilePolicy.find("strict")
        assertEquals("hagezi_pro", profile.filterProfileKey)
        assertTrue(profile.securityFilterEnabled)
        assertTrue(profile.androidAdsFilterEnabled)
    }

    @Test fun lightPresetDisablesOptionalSecurityAndAppAdsLists() {
        val profile = PremiumSecurityProfilePolicy.find("light")
        assertEquals("1hosts_lite", profile.filterProfileKey)
        assertFalse(profile.securityFilterEnabled)
        assertFalse(profile.androidAdsFilterEnabled)
    }

    @Test fun unknownSelectionFallsBackToBalanced() {
        assertEquals("balanced", PremiumSecurityProfilePolicy.find("unknown").key)
        assertEquals("balanced", PremiumSecurityProfilePolicy.find(null).key)
    }

    @Test fun detectsOnlyExactPresetMatches() {
        assertEquals(
            "strict",
            PremiumSecurityProfilePolicy.profileForFilterSettings("hagezi_pro", true, true)?.key
        )
        assertNull(PremiumSecurityProfilePolicy.profileForFilterSettings("hagezi_pro", false, true))
    }
}
