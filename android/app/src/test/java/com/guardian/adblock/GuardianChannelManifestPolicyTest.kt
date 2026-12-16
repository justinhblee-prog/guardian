package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class GuardianChannelManifestPolicyTest {
    private val installed = 2_000_000

    @Test fun manifestForTheInstalledBuildIsUpToDate() {
        assertEquals(
            ChannelManifestVersionDecision.UP_TO_DATE,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = installed,
                installedVersionCode = installed,
                selectedVersionCode = null
            )
        )
    }

    @Test fun manifestOlderThanTheInstalledBuildIsUpToDate() {
        assertEquals(
            ChannelManifestVersionDecision.UP_TO_DATE,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = installed - 1,
                installedVersionCode = installed,
                selectedVersionCode = null
            )
        )
    }

    @Test fun newerManifestIsAnAvailableUpdate() {
        assertEquals(
            ChannelManifestVersionDecision.UPDATE_AVAILABLE,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = installed + 1,
                installedVersionCode = installed,
                selectedVersionCode = null
            )
        )
    }

    @Test fun selectedVersionMustMatchTheManifest() {
        assertEquals(
            ChannelManifestVersionDecision.UPDATE_AVAILABLE,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = installed + 2,
                installedVersionCode = installed,
                selectedVersionCode = installed + 2
            )
        )
        assertEquals(
            ChannelManifestVersionDecision.MISMATCH,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = installed + 3,
                installedVersionCode = installed,
                selectedVersionCode = installed + 2
            )
        )
    }

    @Test fun manifestWithoutAUsableVersionCodeIsRejected() {
        assertEquals(
            ChannelManifestVersionDecision.MISMATCH,
            GuardianChannelManifestPolicy.versionDecision(
                publishedVersionCode = 0,
                installedVersionCode = installed,
                selectedVersionCode = null
            )
        )
    }
}
