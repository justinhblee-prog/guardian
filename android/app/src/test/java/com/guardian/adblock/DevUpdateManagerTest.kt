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
        val manifest = """{"updates":[{"channel":"dev","published":true,"version_code":3986,"version_name":"0.7.77-dev","min_supported_version_code":3985,"release_notes":"Updater verification"}]}"""
        assertEquals(listOf(3986), DevUpdateManager.parseAvailableVersions(manifest, 3985).map { it.versionCode })
        assertTrue(DevUpdateManager.parseAvailableVersions(manifest, 3986).isEmpty())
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
