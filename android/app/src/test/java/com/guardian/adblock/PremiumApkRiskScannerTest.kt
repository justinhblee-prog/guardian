package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumApkRiskScannerTest {
    private fun metadata(
        permissions: List<String> = emptyList(),
        debuggable: Boolean = false,
        testOnly: Boolean = false,
        signer: List<String> = listOf("a".repeat(64))
    ) = PremiumApkMetadata(
        packageName = "com.example.sample",
        versionName = "1.2.3",
        versionCode = 12L,
        requestedPermissions = permissions,
        debuggable = debuggable,
        testOnly = testOnly,
        signerSha256 = signer
    )

    @Test fun ordinaryManifestWithSignerHasNoHeuristicWarning() {
        val result = PremiumApkRiskScanner.analyze(metadata())
        assertEquals(ApkRiskLevel.LOW, result.level)
        assertTrue(result.indicators.isEmpty())
    }

    @Test fun sideloadAndSmsPermissionsRaiseHighRiskSignal() {
        val result = PremiumApkRiskScanner.analyze(metadata(listOf(
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.RECEIVE_SMS"
        )))
        assertEquals(ApkRiskLevel.HIGH, result.level)
        assertTrue(result.indicators.any { it.contains("민감 권한") })
    }

    @Test fun debugOrTestOnlyBuildIsFlagged() {
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(debuggable = true)).level)
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(testOnly = true)).level)
    }

    @Test fun missingSignerCannotBeReportedAsLowRisk() {
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(signer = emptyList())).level)
    }

    @Test fun ordinarySensitivePermissionsRequireReview() {
        val result = PremiumApkRiskScanner.analyze(metadata(listOf("android.permission.CAMERA")))
        assertEquals(ApkRiskLevel.REVIEW, result.level)
    }
}
