package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumPreviewNavigationPolicyTest {
    @Test fun onlyUsersWithoutAnEntitlementOrDevelopmentPreviewNeedActivation() {
        assertTrue(PremiumPreviewNavigationPolicy.requiresLicenseActivation(false, false))
        assertFalse(PremiumPreviewNavigationPolicy.requiresLicenseActivation(false, true))
        assertFalse(PremiumPreviewNavigationPolicy.requiresLicenseActivation(true, false))
        assertFalse(PremiumPreviewNavigationPolicy.requiresLicenseActivation(true, true))
    }

    @Test fun eachPreviewFeatureMapsToItsExistingDestination() {
        assertEquals("rules", PremiumPreviewNavigationPolicy.destinationForPreview("고급 광고·추적 차단"))
        assertEquals("app-exclusions", PremiumPreviewNavigationPolicy.destinationForPreview("앱별 세밀한 보호 제어"))
        assertEquals("activity", PremiumPreviewNavigationPolicy.destinationForPreview("DNS 활동 요약·분석"))
        assertEquals("profile", PremiumPreviewNavigationPolicy.destinationForPreview("보안 프로필 및 자동화"))
        assertEquals("risk", PremiumPreviewNavigationPolicy.destinationForPreview("피싱 링크·APK 위험 신호 검사"))
        assertEquals("report", PremiumPreviewNavigationPolicy.destinationForPreview("프리미엄 리포트 및 통계"))
        assertNull(PremiumPreviewNavigationPolicy.destinationForPreview("unknown"))
    }
}
