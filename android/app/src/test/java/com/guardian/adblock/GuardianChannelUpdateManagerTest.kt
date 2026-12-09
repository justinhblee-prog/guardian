package com.guardian.adblock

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

    @Test fun customerChannelsExcludeAdminOnlyDev() {
        assertTrue(GuardianChannelUpdateManager.isSupportedCustomerChannel("beta"))
        assertTrue(GuardianChannelUpdateManager.isSupportedCustomerChannel("stable"))
        assertFalse(GuardianChannelUpdateManager.isSupportedCustomerChannel("dev"))
        assertFalse(GuardianChannelUpdateManager.isSupportedCustomerChannel("preview"))
    }
}
