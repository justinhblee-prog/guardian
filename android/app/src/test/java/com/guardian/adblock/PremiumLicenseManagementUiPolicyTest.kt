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

    @Test fun compactTriangleUsesUniformDimensions() {
        assertEquals(24, PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)
        assertEquals(16f, PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP)
        assertEquals(38, PremiumLicenseManagementUiPolicy.GENERAL_ROW_HEIGHT_DP)
        assertEquals(13f, PremiumLicenseManagementUiPolicy.GENERAL_ROW_TEXT_SP)
    }
}
