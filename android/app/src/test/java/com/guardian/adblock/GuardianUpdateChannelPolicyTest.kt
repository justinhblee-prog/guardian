package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class GuardianUpdateChannelPolicyTest {
    @Test fun developmentBuildDefaultsToPublicDev() {
        assertEquals(
            1,
            GuardianUpdateChannelPolicy.defaultIndex(
                listOf("안정 (Stable)", "개발 (공개 Dev)", "베타 (Beta)", "개발 (비공개 Dev)"),
                developmentBuild = true
            )
        )
    }

    @Test fun productionBuildDefaultsToStable() {
        assertEquals(
            0,
            GuardianUpdateChannelPolicy.defaultIndex(
                listOf("안정 (Stable)", "베타 (Beta)", "개발 (비공개 Dev)"),
                developmentBuild = false
            )
        )
    }

    @Test fun missingPreferredChannelFallsBackToFirstAvailable() {
        assertEquals(
            0,
            GuardianUpdateChannelPolicy.defaultIndex(listOf("안정 (Stable)"), developmentBuild = true)
        )
    }
}
