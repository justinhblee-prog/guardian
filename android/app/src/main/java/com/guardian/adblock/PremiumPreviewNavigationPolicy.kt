package com.guardian.adblock

/** Keeps preview navigation separate from the signed PRO entitlement gate. */
internal object PremiumPreviewNavigationPolicy {
    fun requiresLicenseActivation(proActive: Boolean, developmentPreview: Boolean): Boolean = !proActive && !developmentPreview

    fun destinationForPreview(featureName: String): String? = when (featureName) {
        "고급 광고·추적 차단" -> "rules"
        "앱별 세밀한 보호 제어" -> "app-exclusions"
        "DNS 활동 요약·분석" -> "activity"
        "보안 프로필 및 자동화" -> "profile"
        "피싱 링크·APK 위험 신호 검사" -> "risk"
        "프리미엄 리포트 및 통계" -> "report"
        else -> null
    }
}
