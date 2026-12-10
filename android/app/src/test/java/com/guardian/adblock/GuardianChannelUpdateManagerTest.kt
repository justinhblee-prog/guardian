package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class GuardianChannelUpdateManagerTest {
    @Test fun acceptsOnlyHttpsPresignedObjectUrls() {
        val api = URL("https://guardian.example")
        assertTrue(
            GuardianChannelUpdateManager.isPrivateUpdateDownloadUrl(
                "https://storage.example/bucket/object?signature=abc", api
            )
        )
        assertFalse(
            GuardianChannelUpdateManager.isPrivateUpdateDownloadUrl(
                "http://storage.example/bucket/object?signature=abc", api
            )
        )
        assertFalse(
            GuardianChannelUpdateManager.isPrivateUpdateDownloadUrl(
                "https://user:pass@storage.example/bucket/object", api
            )
        )
        assertFalse(
            GuardianChannelUpdateManager.isPrivateUpdateDownloadUrl(
                "https://storage.example/bucket/object#fragment", api
            )
        )
    }

    @Test fun selectedVersionIsIncludedForBetaAndStableManifestRequests() {
        assertEquals(
            "/v1/updates/beta?track=PAID&versionCode=4123",
            GuardianChannelUpdateManager.buildManifestPath("beta", GuardianUpdateTrack.PAID, 4123)
        )
        assertEquals(
            "/v1/updates/stable?track=FREE&versionCode=4124",
            GuardianChannelUpdateManager.buildManifestPath("stable", GuardianUpdateTrack.FREE, 4124)
        )
        assertEquals(
            "/v1/updates/stable?track=FREE",
            GuardianChannelUpdateManager.buildManifestPath("stable", GuardianUpdateTrack.FREE, null)
        )
    }

    @Test fun customerChannelsExcludeAdminOnlyDev() {
        assertTrue(GuardianChannelUpdateManager.isSupportedCustomerChannel("beta"))
        assertTrue(GuardianChannelUpdateManager.isSupportedCustomerChannel("stable"))
        assertFalse(GuardianChannelUpdateManager.isSupportedCustomerChannel("dev"))
        assertFalse(GuardianChannelUpdateManager.isSupportedCustomerChannel("preview"))
    }
}
