package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumApkRiskScannerTest {
    private fun metadata(
        permissions: List<String> = emptyList(),
        debuggable: Boolean = false,
        testOnly: Boolean = false,
        signer: List<String> = listOf("a".repeat(64)),
        targetSdk: Int = 35,
        cleartext: Boolean = false,
        exportedUnprotected: Int = 0
    ) = PremiumApkMetadata(
        packageName = "com.example.sample",
        versionName = "1.2.3",
        versionCode = 12L,
        requestedPermissions = permissions,
        debuggable = debuggable,
        testOnly = testOnly,
        signerSha256 = signer,
        targetSdk = targetSdk,
        usesCleartextTraffic = cleartext,
        exportedUnprotectedComponentCount = exportedUnprotected
    )

    @Test fun ordinaryManifestWithSignerHasNoHeuristicWarning() {
        val result = PremiumApkRiskScanner.analyze(metadata())
        assertEquals(ApkRiskLevel.LOW, result.level)
        assertTrue(result.indicators.isEmpty())
        assertEquals(0, result.riskScore)
    }

    @Test fun sideloadAndSmsPermissionsRaiseHighRiskSignal() {
        val result = PremiumApkRiskScanner.analyze(metadata(listOf(
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.RECEIVE_SMS"
        )))
        assertEquals(ApkRiskLevel.HIGH, result.level)
        assertTrue(result.indicators.any { it.contains("민감 권한") })
    }

    @Test fun dangerousPermissionCombinationsAddDedicatedFindings() {
        val result = PremiumApkRiskScanner.analyze(metadata(listOf(
            "android.permission.READ_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.SEND_SMS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.RECORD_AUDIO"
        )))
        assertTrue(result.indicators.any { it.contains("SMS 읽기·수신·전송") })
        assertTrue(result.indicators.any { it.contains("정밀 위치와 마이크") })
        assertTrue(result.riskScore >= 55)
        assertEquals(ApkRiskLevel.HIGH, result.level)
    }

    @Test fun cleartextAndUnprotectedExportedComponentsRequireReview() {
        val result = PremiumApkRiskScanner.analyze(metadata(
            cleartext = true,
            exportedUnprotected = 2
        ))
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("HTTP") })
        assertTrue(result.indicators.any { it.contains("외부에 노출") })
    }

    @Test fun oldTargetSdkRequiresReview() {
        val result = PremiumApkRiskScanner.analyze(metadata(targetSdk = 27))
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("targetSdk") })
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

    @Test fun dexApiReferenceContributesEvidenceAndRiskScore() {
        val result = PremiumApkRiskScanner.analyze(
            metadata().copy(dexIndicators = listOf("동적 코드 로딩 API 참조"))
        )
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("DEX 코드 문자열 참조") })
        assertEquals(8, result.riskScore)
    }

    @Test fun truncatedDexScanIsDisclosedInFindings() {
        val result = PremiumApkRiskScanner.analyze(
            metadata().copy(dexScanTruncated = true)
        )
        assertTrue(result.indicators.any { it.contains("용량 한도") })
    }
}
