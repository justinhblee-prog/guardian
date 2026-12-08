package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumApkRiskScannerTest {
    private fun safeMetadata(
        permissions: List<String> = emptyList(),
        debuggable: Boolean = false,
        testOnly: Boolean = false,
        signer: List<String> = listOf("A".repeat(64)),
        targetSdk: Int = 35,
        cleartext: Boolean = false,
        exported: Int = 0,
        dexIndicators: List<String> = emptyList(),
        truncated: Boolean = false
    ) = PremiumApkMetadata(
        packageName = "com.example.sample",
        versionName = "1.0.0",
        versionCode = 1,
        requestedPermissions = permissions,
        debuggable = debuggable,
        testOnly = testOnly,
        signerSha256 = signer,
        targetSdk = targetSdk,
        usesCleartextTraffic = cleartext,
        exportedUnprotectedComponentCount = exported,
        dexIndicators = dexIndicators,
        dexScanTruncated = truncated
    )

    @Test fun cleanSignedApkIsLowRisk() {
        val result = PremiumApkRiskScanner.analyze(safeMetadata())
        assertEquals(ApkRiskLevel.LOW, result.level)
        assertEquals(0, result.riskScore)
        assertTrue(result.indicators.isEmpty())
    }

    @Test fun sensitiveSmsPermissionsEscalateToHighRisk() {
        val result = PremiumApkRiskScanner.analyze(
            safeMetadata(
                permissions = listOf(
                    "android.permission.READ_SMS",
                    "android.permission.RECEIVE_SMS",
                    "android.permission.SEND_SMS"
                )
            )
        )
        assertEquals(ApkRiskLevel.HIGH, result.level)
        assertTrue(result.indicators.any { it.contains("SMS 읽기·수신·전송") })
        assertTrue(result.riskScore >= 55)
    }

    @Test fun installAndOverlayPermissionCombinationIsFlagged() {
        val result = PremiumApkRiskScanner.analyze(
            safeMetadata(
                permissions = listOf(
                    "android.permission.REQUEST_INSTALL_PACKAGES",
                    "android.permission.SYSTEM_ALERT_WINDOW"
                )
            )
        )
        assertEquals(ApkRiskLevel.HIGH, result.level)
        assertTrue(result.indicators.any { it.contains("앱 설치 권한과 화면 오버레이") })
    }

    @Test fun cleartextExportedComponentsAndDexIndicatorsRequireReview() {
        val result = PremiumApkRiskScanner.analyze(
            safeMetadata(
                targetSdk = 27,
                cleartext = true,
                exported = 2,
                dexIndicators = listOf("SMS API method reference", "dynamic loader"),
                truncated = true
            )
        )
        assertEquals(ApkRiskLevel.REVIEW, result.level)
        assertTrue(result.indicators.any { it.contains("암호화되지 않은 HTTP") })
        assertTrue(result.indicators.any { it.contains("외부에 노출") })
        assertTrue(result.indicators.any { it.contains("용량 한도") })
    }

    @Test fun debugTestOnlyAndMissingSignerAreHighRisk() {
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(safeMetadata(debuggable = true)).level)
        assertEquals(ApkRiskLevel.HIGH, PremiumApkRiskScanner.analyze(safeMetadata(testOnly = true)).level)
        val missingSigner = PremiumApkRiskScanner.analyze(safeMetadata(signer = emptyList()))
        assertEquals(ApkRiskLevel.HIGH, missingSigner.level)
        assertTrue(missingSigner.indicators.any { it.contains("서명 인증서") })
    }

    @Test fun riskScoreIsCappedAtOneHundredAndPermissionCountIsUnique() {
        val result = PremiumApkRiskScanner.analyze(
            safeMetadata(
                permissions = listOf(
                    "android.permission.REQUEST_INSTALL_PACKAGES",
                    "android.permission.SYSTEM_ALERT_WINDOW",
                    "android.permission.READ_SMS",
                    "android.permission.RECEIVE_SMS",
                    "android.permission.SEND_SMS",
                    "android.permission.READ_CALL_LOG",
                    "android.permission.WRITE_CALL_LOG",
                    "android.permission.PROCESS_OUTGOING_CALLS",
                    "android.permission.RECORD_AUDIO",
                    "android.permission.READ_CONTACTS",
                    "android.permission.READ_CONTACTS"
                ),
                debuggable = true,
                testOnly = true,
                signer = emptyList(),
                cleartext = true,
                exported = 5,
                dexIndicators = List(8) { "sensitive reference $it" }
            )
        )
        assertEquals(100, result.riskScore)
        assertEquals(10, result.requestedPermissionCount)
    }
}
