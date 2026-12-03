package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumSecurityProfileTest {
    @Test fun allPresetsKeepDistinctFilterStrengthChoices() {
        assertEquals("adguard", PremiumSecurityProfile.BALANCED.filterProfileKey)
        assertEquals("hagezi_pro", PremiumSecurityProfile.STRICT.filterProfileKey)
        assertEquals("1hosts_lite", PremiumSecurityProfile.LIGHT.filterProfileKey)
    }


    @Test fun everyPresetResolvesToAnAvailableFilterSource() {
        val availableKeys = FilterListManager.availableProfiles().map { it.key }.toSet()
        PremiumSecurityProfile.entries.forEach { profile ->
            assertTrue(
                "Missing filter source for ${profile.id}: ${profile.filterProfileKey}",
                profile.filterProfileKey in availableKeys
            )
        }
    }

    @Test fun unknownOrMissingStoredProfileFallsBackToBalanced() {
        assertEquals(PremiumSecurityProfile.BALANCED, PremiumSecurityProfile.fromFilterProfileKey(null))
        assertEquals(PremiumSecurityProfile.BALANCED, PremiumSecurityProfile.fromFilterProfileKey("unknown"))
    }

    @Test fun storedFilterProfileResolvesToMatchingPreset() {
        PremiumSecurityProfile.entries.forEach { profile ->
            assertEquals(profile, PremiumSecurityProfile.fromFilterProfileKey(profile.filterProfileKey))
        }
    }
}
