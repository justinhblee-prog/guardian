package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseExpiryDisplayTest {
    @Test fun legacyShortLivedTokenRequiresServerConfirmation() {
        val tokenExpiry = 1_800_000_000L
        assertTrue(LicenseExpiryDisplay.requiresServerConfirmation(tokenExpiry, tokenExpiry))
    }

    @Test fun refreshedAnnualLicenseShowsActualExpiry() {
        assertFalse(LicenseExpiryDisplay.requiresServerConfirmation(
            licenseExpiresAt = 1_831_536_000L,
            tokenExpiresAt = 1_800_086_400L
        ))
    }

    @Test fun permanentLicenseSentinelIsNotTreatedAsLegacyExpiry() {
        assertFalse(LicenseExpiryDisplay.requiresServerConfirmation(
            licenseExpiresAt = 253402300799L,
            tokenExpiresAt = 1_800_086_400L
        ))
    }
}
