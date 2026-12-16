package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class GuardianChannelUpdateManagerTest {
    private val apiBase = URL("https://guardian.example")
    private val installedVersionCode = 2_000_000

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

    @Test fun stableManifestForTheInstalledBuildIsReportedAsUpToDate() {
        // The server publishes 1.0.0 / 2000000 to STABLE while 1.0.0 / 2000000 is installed.
        assertNull(
            GuardianChannelUpdateManager.parseManifestUpdate(
                body = manifestBody(versionCode = installedVersionCode, versionName = "1.0.0"),
                channel = "stable",
                track = GuardianUpdateTrack.FREE,
                selectedVersionCode = null,
                installedVersionCode = installedVersionCode,
                apiBase = apiBase
            )
        )
    }

    @Test fun publishedManifestOlderThanTheInstalledBuildIsReportedAsUpToDate() {
        assertNull(
            GuardianChannelUpdateManager.parseManifestUpdate(
                body = manifestBody(versionCode = installedVersionCode - 1, versionName = "0.9.9"),
                channel = "stable",
                track = GuardianUpdateTrack.FREE,
                selectedVersionCode = null,
                installedVersionCode = installedVersionCode,
                apiBase = apiBase
            )
        )
    }

    @Test fun betaManifestForTheInstalledBuildIsReportedAsUpToDate() {
        assertNull(
            GuardianChannelUpdateManager.parseManifestUpdate(
                body = manifestBody(
                    channel = "beta",
                    versionCode = installedVersionCode,
                    versionName = "1.0.1-beta"
                ),
                channel = "beta",
                track = GuardianUpdateTrack.FREE,
                selectedVersionCode = null,
                installedVersionCode = installedVersionCode,
                apiBase = apiBase
            )
        )
    }

    @Test fun newerStableManifestReturnsTheUpdate() {
        val update = GuardianChannelUpdateManager.parseManifestUpdate(
            body = manifestBody(versionCode = installedVersionCode + 1, versionName = "1.0.1"),
            channel = "stable",
            track = GuardianUpdateTrack.FREE,
            selectedVersionCode = null,
            installedVersionCode = installedVersionCode,
            apiBase = apiBase
        )
        assertEquals("1.0.1", update?.versionName)
        assertEquals(installedVersionCode + 1, update?.versionCode)
        assertEquals("릴리스 노트", update?.notes)
    }

    @Test(expected = IllegalArgumentException::class)
    fun manifestForADifferentSelectedVersionStillFails() {
        GuardianChannelUpdateManager.parseManifestUpdate(
            body = manifestBody(versionCode = installedVersionCode + 3, versionName = "1.0.3"),
            channel = "stable",
            track = GuardianUpdateTrack.FREE,
            selectedVersionCode = installedVersionCode + 2,
            installedVersionCode = installedVersionCode,
            apiBase = apiBase
        )
    }

    @Test fun manifestWithoutAnUpdateObjectMeansNothingToInstall() {
        assertNull(
            GuardianChannelUpdateManager.parseManifestUpdate(
                body = "{\"update\":null}",
                channel = "stable",
                track = GuardianUpdateTrack.FREE,
                selectedVersionCode = null,
                installedVersionCode = installedVersionCode,
                apiBase = apiBase
            )
        )
    }

    private fun manifestBody(
        channel: String = "stable",
        track: String = "FREE",
        versionCode: Int,
        versionName: String,
        minSupportedVersionCode: Int = 1,
        sizeBytes: Long = 4_194_304L,
        apkUrl: String = "https://storage.example/guardian-android.apk?signature=abc"
    ): String = """
        {
          "update": {
            "channel": "$channel",
            "track": "$track",
            "versionCode": $versionCode,
            "versionName": "$versionName",
            "sha256": "${"ab".repeat(32)}",
            "signerSha256": "${"cd".repeat(32)}",
            "sizeBytes": $sizeBytes,
            "minSupportedVersionCode": $minSupportedVersionCode,
            "releaseNotes": "릴리스 노트",
            "apkUrl": "$apkUrl"
          }
        }
    """.trimIndent()
}
