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
    @Test fun parsesOnlyPublishedNewerDevelopmentVersionsAndSortsNewestFirst() {
        val body = """{"updates":[
            {"channel":"dev","version_code":3985,"version_name":"0.7.76-dev","published":true,"release_notes":"new"},
            {"channel":"stable","version_code":9000,"version_name":"1.0.0","published":true},
            {"channel":"dev","version_code":3984,"version_name":"0.7.75-dev","published":true},
            {"channel":"dev","version_code":3986,"version_name":"0.7.77-dev","published":false},
            {"channel":"dev","version_code":3987,"version_name":"invalid","published":true}
        ]}"""
        val versions = DevUpdateManager.parseAvailableVersions(body, 3983)
        assertEquals(listOf(3985), versions.map { it.versionCode })
        assertEquals("new", versions.first().releaseNotes)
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
