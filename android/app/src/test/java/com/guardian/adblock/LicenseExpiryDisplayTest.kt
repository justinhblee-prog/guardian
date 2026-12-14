package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseExpiryDisplayTest {
    @Test fun legacyTokenWithoutLicenseExpiryRequiresServerConfirmation() {
        assertTrue(LicenseExpiryDisplay.requiresServerConfirmation(
            hasExplicitLicenseExpiry = false
        ))
    }

    @Test fun explicitAnnualLicenseExpiryDoesNotRequireServerConfirmation() {
        assertFalse(LicenseExpiryDisplay.requiresServerConfirmation(
            hasExplicitLicenseExpiry = true
        ))
    }
}
