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

    @Test fun published3986DevReleaseIsSelectableFrom3985AndNotFrom3986() {
        assertTrue(DevUpdateManager.isSelectableDevVersion("dev", true, 3986, "0.7.77-dev", 3985, 3985))
        assertFalse(DevUpdateManager.isSelectableDevVersion("dev", true, 3986, "0.7.77-dev", 3986, 3985))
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

    @Test fun betaAndDevChannelsAcceptOnlyTheirOwnPublishedVersions() {
        assertTrue(DevUpdateManager.isSelectableChannelVersion("beta", true, 4100, "1.0.0-beta.2", 4000))
        assertTrue(DevUpdateManager.isSelectableChannelVersion("dev", true, 4101, "1.0.1-dev", 4000))
        assertFalse(DevUpdateManager.isSelectableChannelVersion("beta", true, 4100, "1.0.0-dev", 4000))
        assertFalse(DevUpdateManager.isSelectableChannelVersion("dev", true, 4100, "1.0.0-beta.2", 4000))
        assertFalse(DevUpdateManager.isSelectableChannelVersion("beta", false, 4100, "1.0.0-beta.2", 4000))
    }
