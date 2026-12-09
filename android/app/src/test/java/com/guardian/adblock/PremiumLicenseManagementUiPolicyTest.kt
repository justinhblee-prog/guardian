package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumLicenseManagementUiPolicyTest {
    @Test fun activeProManagementExpandsOnlyWhenRequested() {
        assertTrue(PremiumLicenseManagementUiPolicy.shouldExpandManagement(true, true))
        assertFalse(PremiumLicenseManagementUiPolicy.shouldExpandManagement(true, false))
        assertFalse(PremiumLicenseManagementUiPolicy.shouldExpandManagement(false, true))
    }

    @Test fun rightChevronIsApproximatelyOneQuarterOfPreviousControlSize() {
        assertEquals(9, PremiumLicenseManagementUiPolicy.CHEVRON_SIZE_DP)
        assertEquals(5f, PremiumLicenseManagementUiPolicy.CHEVRON_TEXT_SP)
    }
}
