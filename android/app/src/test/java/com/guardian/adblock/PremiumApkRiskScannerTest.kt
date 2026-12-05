package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumApkRiskScannerTest {
    private fun metadata(
        permissions: List<String> = emptyList(),
        debuggable: Boolean = false,
        testOnly: Boolean = false,
        signerSha256: List<String> = listOf("A".repeat(64)),
        targetSdk: Int = 35,
        usesCleartextTraffic: Boolean = false,
        exportedUnprotectedComponentCount: Int = 0,
        dexIndicators: List<String> = emptyList(),
        dexScanTruncated: Boolean = false
    ) = PremiumApkMetadata(
        packageName = "com.example.sample",
        versionName = "1.0",
        versionCode = 1L,
        requestedPermissions = permissions,
        debuggable = debuggable,
        testOnly = testOnly,
        signerSha256 = signerSha256,
        targetSdk = targetSdk,
        usesCleartextTraffic = usesCleartextTraffic,
        exportedUnprotectedComponentCount = exportedUnprotectedComponentCount,
        dexIndicators = dexIndicators,
        dexScanTruncated = dexScanTruncated
    )

    @Test
    fun signedApkWithoutRiskSignalsIsLowRisk() {
        val result = PremiumApkRiskScanner.analyze(metadata())
        assertEquals(ApkRiskLevel.LOW, result.level)
        assertEquals(0, result.riskScore)
        assertTrue(result.indicators.isEmpty())
    }

    @Test
    fun installerAndOverlayPermissionsTogetherAreHighRisk() {
        val result = PremiumApkRiskScanner.analyze(
            metadata(
                permissions = listOf(
                    "android.permission.REQUEST_INSTALL_PACKAGES",
                    "android.permission.SYSTEM_ALERT_WINDOW"
                )
            )
        )
        assertEquals(ApkRiskLevel.HIGH, result.level)
        assertTrue(result.indicators.any { it.contains("앱 설치 권한과 화면 오버레이 권한") })
    }

    @Test
    fun sensitivePermissionsRequireReview() {
        val result = PremiumApkRiskScanner.analyze(
            metadata(permissions = listOf("android.permission.CAMERA"))
        )
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("추가 확인이 필요한 권한") })
    }

    @Test
    fun debuggableTestOnlyAndUnsignedPackagesAreHighRisk() {
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(debuggable = true)).level)
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(testOnly = true)).level)
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(metadata(signerSha256 = emptyList())).level)
    }

    @Test
    fun cleartextAndUnprotectedExportedComponentsRequireReview() {
        val result = PremiumApkRiskScanner.analyze(
            metadata(usesCleartextTraffic = true, exportedUnprotectedComponentCount = 1)
        )
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("암호화되지 않은 HTTP") })
        assertTrue(result.indicators.any { it.contains("외부에 노출") })
    }

    @Test
    fun oldTargetSdkAndDexApiIndicatorsRequireReview() {
        val oldTarget = PremiumApkRiskScanner.analyze(metadata(targetSdk = 27))
        val dexIndicator = PremiumApkRiskScanner.analyze(metadata(dexIndicators = listOf("SMS API")))
        assertEquals(ApkRiskLevel.REVIEW, oldTarget.level)
        assertEquals(ApkRiskLevel.REVIEW, dexIndicator.level)
    }

    @Test
    fun truncatedDexScanCannotBeReportedAsLowRisk() {
        val result = PremiumApkRiskScanner.analyze(metadata(dexScanTruncated = true))
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("일부 코드 문자열을 검사하지 못했습니다") })
    }
}
