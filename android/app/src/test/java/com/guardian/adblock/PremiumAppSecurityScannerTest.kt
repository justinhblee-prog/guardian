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
        signer: Boolean = true
    ) = PremiumAppSecurityInput(
        packageName = "com.example.app",
        appLabel = "Example",
        isSystemApp = system,
        isDebuggable = debuggable,
        targetSdkVersion = targetSdk,
        installerPackageName = installer,
        requestedPermissions = permissions,
        hasSigningCertificate = signer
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

    @Test fun aSingleSensitivePermissionAloneIsNotFlagged() {
        val result = PremiumAppSecurityScanner.analyze(input(
            permissions = setOf("android.permission.REQUEST_INSTALL_PACKAGES")
        ))
        assertNull(result)
    }
}
