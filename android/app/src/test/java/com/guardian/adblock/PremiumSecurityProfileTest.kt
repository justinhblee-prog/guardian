package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class PremiumSecurityProfileTest {
    @Test fun allPresetsKeepDistinctFilterStrengthChoices() {
        assertEquals("adguard", PremiumSecurityProfile.BALANCED.filterProfileKey)
        assertEquals("hagezi_pro", PremiumSecurityProfile.STRICT.filterProfileKey)
        assertEquals("1hosts_lite", PremiumSecurityProfile.LIGHT.filterProfileKey)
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
