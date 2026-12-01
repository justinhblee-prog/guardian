package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumAppSecurityScannerTest {
    private fun input(
        system: Boolean = false,
        debuggable: Boolean = false,
        targetSdk: Int = 35,
        installer: String? = "com.android.vending",
        permissions: Set<String> = emptySet(),
        signer: Boolean = true,
        codeIndicators: List<String> = emptyList()
    ) = PremiumAppSecurityInput(
        packageName = "com.example.app",
        appLabel = "Example",
        isSystemApp = system,
        isDebuggable = debuggable,
        targetSdkVersion = targetSdk,
        installerPackageName = installer,
        requestedPermissions = permissions,
        hasSigningCertificate = signer,
        codeIndicators = codeIndicators
    )

    @Test fun cleanUserAppHasNoFinding() {
        assertNull(PremiumAppSecurityScanner.analyze(input()))
    }

    @Test fun systemAppsAreNotReportedByThisUserAppTriage() {
        assertNull(PremiumAppSecurityScanner.analyze(input(system = true, debuggable = true)))
    }

    @Test fun installOverlayAndSmsCombinationGetsHighSignalReview() {
        val result = PremiumAppSecurityScanner.analyze(input(
            permissions = setOf(
                "android.permission.REQUEST_INSTALL_PACKAGES",
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.READ_SMS"
            )
        ))
        assertEquals(PremiumAppRiskLevel.HIGH_SIGNAL, result?.level)
        assertTrue(result!!.indicators.size >= 2)
    }

    @Test fun debuggableAppIsFlaggedForReviewNotMalware() {
        val result = PremiumAppSecurityScanner.analyze(input(debuggable = true))
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
    }

    @Test fun oldTargetSdkIsFlaggedForReview() {
        val result = PremiumAppSecurityScanner.analyze(input(targetSdk = 25))
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
        assertTrue(result!!.indicators.any { it.contains("25") })
    }

    @Test fun unknownInstallerOnlyMattersWhenSensitivePermissionsAreRequested() {
        assertNull(PremiumAppSecurityScanner.analyze(input(installer = null)))
        val result = PremiumAppSecurityScanner.analyze(input(
            installer = null,
            permissions = setOf("android.permission.READ_SMS")
        ))
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
    }

    @Test fun missingSigningCertificateIsFlaggedForReview() {
        val result = PremiumAppSecurityScanner.analyze(input(signer = false))
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
    }

    @Test fun staticDexSignalsAreIncludedInTheAppFinding() {
        val result = PremiumAppSecurityScanner.analyze(input(
            codeIndicators = listOf("동적 DEX 코드 로딩 API 참조")
        ))
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
        assertTrue(result!!.indicators.any { it.contains("DEX") })
    }

    @Test fun combinedSmsAccessibilityAndDynamicCodeSignalsGetHighSignalReview() {
        val result = PremiumAppSecurityScanner.analyze(input(
            codeIndicators = listOf(
                "SMS 발송 API 참조",
                "접근성 서비스 API 또는 선언 참조",
                "동적 DEX 코드 로딩 API 참조"
            )
        ))
        assertEquals(PremiumAppRiskLevel.HIGH_SIGNAL, result?.level)
    }

    @Test fun codeSignalsAloneAreReviewSignals() {
        val result = PremiumAppSecurityScanner.analyze(
            input().copy(codeIndicators = listOf("동적 DEX 코드 로딩 API 참조"))
        )
        assertEquals(PremiumAppRiskLevel.REVIEW, result?.level)
        assertTrue(result!!.indicators.any { it.contains("동적 DEX") })
    }

    @Test fun combinedSmsAccessibilityAndDynamicCodeSignalsAreHighSignal() {
        val result = PremiumAppSecurityScanner.analyze(
            input().copy(
                codeIndicators = listOf(
                    "SMS 발송 API 참조",
                    "접근성 서비스 API 또는 선언 참조",
                    "동적 DEX 코드 로딩 API 참조"
                )
            )
        )
        assertEquals(PremiumAppRiskLevel.HIGH_SIGNAL, result?.level)
    }

    @Test fun aSingleSensitivePermissionAloneIsNotFlagged() {
        val result = PremiumAppSecurityScanner.analyze(input(
            permissions = setOf("android.permission.REQUEST_INSTALL_PACKAGES")
        ))
        assertNull(result)
    }
}
