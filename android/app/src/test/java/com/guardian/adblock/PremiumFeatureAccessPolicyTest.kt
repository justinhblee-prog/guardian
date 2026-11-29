package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumFeatureAccessPolicyTest {
    @Test fun verifiedSignedEntitlementEnablesPremiumFeaturesInRelease() {
        assertTrue(PremiumFeatureAccessPolicy.canAccess(
            verifiedEntitlement = true,
            developmentPreview = false
        ))
    }

    @Test fun freeOrExpiredReleaseLicenseCannotAccessPremiumFeatures() {
        assertFalse(PremiumFeatureAccessPolicy.canAccess(
            verifiedEntitlement = false,
            developmentPreview = false
        ))
    }

    @Test fun debugPreviewDoesNotRequireOrCreateAnEntitlement() {
        assertTrue(PremiumFeatureAccessPolicy.canAccess(
            verifiedEntitlement = false,
            developmentPreview = true
        ))
    }
}
