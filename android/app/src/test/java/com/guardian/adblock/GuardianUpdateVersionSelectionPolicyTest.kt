package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianUpdateVersionSelectionPolicyTest {
    private fun version(code: Int) = GuardianDevUpdateVersion(
        versionName = "0.7.${code}-dev",
        versionCode = code,
        releaseNotes = "",
        publishedAt = ""
    )

    @Test fun limitsEveryChannelVersionListToTheLatestThreeEntries() {
        assertEquals(
            listOf(406, 405, 404),
            GuardianUpdateVersionSelectionPolicy.latestThree(
                listOf(version(406), version(405), version(404), version(403), version(402))
            ).map { it.versionCode }
        )
    }

    @Test fun invalidatesDownloadedApkWhenSelectionChangesOrClears() {
        assertTrue(GuardianUpdateVersionSelectionPolicy.shouldInvalidateDownloadedApk(405, 406))
        assertTrue(GuardianUpdateVersionSelectionPolicy.shouldInvalidateDownloadedApk(405, null))
        assertTrue(GuardianUpdateVersionSelectionPolicy.shouldInvalidateDownloadedApk(null, 406))
        assertFalse(GuardianUpdateVersionSelectionPolicy.shouldInvalidateDownloadedApk(405, 405))
    }
}
