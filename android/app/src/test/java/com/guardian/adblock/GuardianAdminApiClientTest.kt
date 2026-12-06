package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianAdminApiClientTest {
    @Test fun acceptsNeonJwtLengthWithoutWhitespace() {
        assertTrue(GuardianAdminApiClient.isValidAccessTokenFormat("a".repeat(32)))
        assertTrue(GuardianAdminApiClient.isValidAccessTokenFormat("a".repeat(4096)))
        assertFalse(GuardianAdminApiClient.isValidAccessTokenFormat("a".repeat(31)))
        assertFalse(GuardianAdminApiClient.isValidAccessTokenFormat("a".repeat(16_385)))
        assertFalse(GuardianAdminApiClient.isValidAccessTokenFormat("a".repeat(31) + " "))
        assertFalse(GuardianAdminApiClient.isValidAccessTokenFormat(""))
    }

    @Test fun enforcesLicenseDurationAndDeviceLimits() {
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(7, 3, "short_7d"))
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(30, 2, "monthly_30d"))
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(90, 3, "quarterly_90d"))
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(365, 3, "annual_365d"))
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(730, 2, "custom"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(8, 3, "short_7d"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(0, 3, "custom"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(365, 0, "annual_365d"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(365, 21, "annual_365d"))
        assertTrue(GuardianAdminApiClient.isValidIssueParameters(36_500, 3, "lifetime"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(365, 3, "lifetime"))
        assertFalse(GuardianAdminApiClient.isValidIssueParameters(36_500, 21, "lifetime"))
    }
}
