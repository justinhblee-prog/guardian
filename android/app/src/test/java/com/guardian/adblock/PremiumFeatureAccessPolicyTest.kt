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

    @Test fun activeLicenseHidesActivationFormAndDevelopmentPreview() {
        assertFalse(PremiumFeatureAccessPolicy.showActivationForm(verifiedEntitlement = true))
        assertFalse(PremiumFeatureAccessPolicy.isDevelopmentPreview(
            verifiedEntitlement = true,
            debugBuild = true
        ))
        assertTrue(PremiumFeatureAccessPolicy.showActivationForm(verifiedEntitlement = false))
        assertTrue(PremiumFeatureAccessPolicy.isDevelopmentPreview(
            verifiedEntitlement = false,
            debugBuild = true
        ))
    }

    @Test fun premiumSectionTitleChangesAfterActivation() {
        assertTrue(PremiumFeatureAccessPolicy.featureSectionTitle(false).contains("미리보기"))
        assertTrue(PremiumFeatureAccessPolicy.featureSectionTitle(true).contains("PRO 기능"))
        assertFalse(PremiumFeatureAccessPolicy.featureSectionTitle(true).contains("미리보기"))
    }
}
