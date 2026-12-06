package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class DevUpdateManagerTest {
    @Test fun acceptsOnlyNewerReleaseWhoseTagMatchesManifest() {
        assertTrue(DevUpdateManager.isNewerMatchingRelease(47, 48, 48))
        assertTrue(DevUpdateManager.isNewerMatchingRelease(47, 120, 120))
    }

    @Test fun rejectsSameOrOlderInstalledVersion() {
        assertFalse(DevUpdateManager.isNewerMatchingRelease(48, 48, 48))
        assertFalse(DevUpdateManager.isNewerMatchingRelease(49, 48, 48))
    }

    @Test fun rejectsTagAndManifestVersionMismatch() {
        assertFalse(DevUpdateManager.isNewerMatchingRelease(47, 49, 48))
        assertFalse(DevUpdateManager.isNewerMatchingRelease(47, 48, 49))
    }
    @Test fun selectsOnlyPublishedNewerDevelopmentVersionsWithValidNames() {
        assertTrue(DevUpdateManager.isSelectableDevVersion("dev", true, 3985, "0.7.76-dev", 3983))
        assertFalse(DevUpdateManager.isSelectableDevVersion("stable", true, 9000, "1.0.0", 3983))
        assertFalse(DevUpdateManager.isSelectableDevVersion("dev", false, 3986, "0.7.77-dev", 3983))
        assertFalse(DevUpdateManager.isSelectableDevVersion("dev", true, 3983, "0.7.74-dev", 3983))
        assertFalse(DevUpdateManager.isSelectableDevVersion("dev", true, 3987, "invalid", 3983))
        assertFalse(DevUpdateManager.isSelectableDevVersion("dev", true, 3988, "0.7.79-dev", 3983, 3984))
    }

    @Test fun selectsBetaAndDevOnlyWithTheirOwnVersionNamingRules() {
        assertTrue(DevUpdateManager.isSelectablePrivateVersion("beta", true, 3985, "0.8.0-beta", 3983))
        assertTrue(DevUpdateManager.isSelectablePrivateVersion("beta", true, 3986, "0.8.0-beta.1", 3983))
        assertTrue(DevUpdateManager.isSelectablePrivateVersion("dev", true, 3987, "0.8.1-dev", 3983))
        assertFalse(DevUpdateManager.isSelectablePrivateVersion("beta", true, 3988, "0.8.1-dev", 3983))
        assertFalse(DevUpdateManager.isSelectablePrivateVersion("dev", true, 3989, "0.8.1-beta", 3983))
        assertFalse(DevUpdateManager.isSelectablePrivateVersion("stable", true, 3990, "1.0.0", 3983))
        assertFalse(DevUpdateManager.isSelectablePrivateVersion("beta", false, 3991, "0.8.2-beta", 3983))
    }

    @Test fun showsAllThreeChannelsButGatesPrivateChoicesUntilAdminAuthentication() {
        assertEquals(listOf("stable", "beta", "dev"), GuardianUpdateChannelPolicy.availableChannels())
        assertTrue(GuardianUpdateChannelPolicy.isSelectable("stable", false))
        assertFalse(GuardianUpdateChannelPolicy.isSelectable("beta", false))
        assertFalse(GuardianUpdateChannelPolicy.isSelectable("dev", false))
        assertTrue(GuardianUpdateChannelPolicy.isSelectable("beta", true))
        assertTrue(GuardianUpdateChannelPolicy.isSelectable("dev", true))
        assertFalse(GuardianUpdateChannelPolicy.isSelectable("unknown", true))
    }

    @Test fun acceptsOnlyCredentialFreeHttpsDownloadUrls() {
        assertTrue(DevUpdateManager.isSecureDownloadUrl(
            "https://storage.example.com/guardian/dev.apk?signature=short-lived"
        ))
        assertFalse(DevUpdateManager.isSecureDownloadUrl(
            "http://storage.example.com/guardian/dev.apk"
        ))
        assertFalse(DevUpdateManager.isSecureDownloadUrl(
            "https:///guardian/dev.apk"
        ))
        assertFalse(DevUpdateManager.isSecureDownloadUrl(
            "https://user@storage.example.com/guardian/dev.apk"
        ))
        assertFalse(DevUpdateManager.isSecureDownloadUrl(
            "https://storage.example.com/guardian/dev.apk#fragment"
        ))
    }

}
