package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevUpdateManagerTest {
    @Test fun releaseTagSequenceIsIndependentFromAndroidVersionCode() {
        assertTrue(DevUpdateManager.shouldFetchReleaseManifest(3844, 64))
        assertTrue(DevUpdateManager.shouldFetchReleaseManifest(64, 3844))
    }

    @Test fun acceptsOnlyManifestVersionCodeNewerThanInstalledBuild() {
        assertTrue(DevUpdateManager.isNewerMatchingRelease(77, 3844, 3845))
        assertTrue(DevUpdateManager.isNewerMatchingRelease(77, 3845, 3844))
        assertFalse(DevUpdateManager.isNewerMatchingRelease(3844, 64, 64))
        assertFalse(DevUpdateManager.isNewerMatchingRelease(3844, 3845, 3844))
        assertFalse(DevUpdateManager.isNewerMatchingRelease(3844, 3845, 3843))
    }

    @Test fun atomFallbackAcceptsOnlyCanonicalGuardianDevReleaseTags() {
        val feed = "https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v72\\n" +
            "https://github.com/attacker/guardian/releases/tag/guardian-dev-v999\\n" +
            "https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v71\\n" +
            "https://github.com/justinhblee-prog/guardian/releases/tag/guardian-dev-v72"
        assertTrue(DevUpdateManager.atomTagsFromFeed(feed) == listOf("guardian-dev-v72", "guardian-dev-v71"))
    }
    @Test fun acceptsOnlyCanonicalGuardianDevelopmentReleaseAssets() {
        val releaseBase = "https://github.com/justinhblee-prog/guardian/releases/download/guardian-dev-v48/"
        assertTrue(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.apk", "guardian-android-dev.apk", 48
        ))
        assertTrue(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.json", "guardian-android-dev.json", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.apk", "guardian-android-dev.apk", 49
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "other.apk", "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "../guardian-android-dev.apk", "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.apk?redirect=https://evil.example",
            "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.apk#fragment", "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            "http://github.com/justinhblee-prog/guardian/releases/download/guardian-dev-v48/guardian-android-dev.apk",
            "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            "https://github.com.attacker.example/justinhblee-prog/guardian/releases/download/guardian-dev-v48/guardian-android-dev.apk",
            "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            "https://user@github.com/justinhblee-prog/guardian/releases/download/guardian-dev-v48/guardian-android-dev.apk",
            "guardian-android-dev.apk", 48
        ))
        assertFalse(DevUpdateManager.isGuardianDevReleaseAssetUrl(
            releaseBase + "guardian-android-dev.apk", "arbitrary.zip", 48
        ))
    }

}
