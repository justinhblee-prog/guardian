package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumAppSecurityReportBuilderTest {
    @Test
    fun reportInterpolatesCountsAndFindingDetails() {
        val summary = PremiumAppSecuritySummary(
            scannedApps = 12,
            findings = listOf(
                PremiumAppSecurityFinding(
                    packageName = "com.example.review",
                    appLabel = "Example Review",
                    level = PremiumAppRiskLevel.REVIEW,
                    indicators = listOf("디버그 가능 플래그가 설정되어 있습니다.")
                ),
                PremiumAppSecurityFinding(
                    packageName = "com.example.high",
                    appLabel = "Example High",
                    level = PremiumAppRiskLevel.HIGH_SIGNAL,
                    indicators = listOf("SMS와 오버레이 권한을 함께 요청합니다.")
                )
            ),
            inventoryAvailable = true,
            inventoryMessage = null,
            codeAnalyzedApps = 10,
            codeAnalysisSkippedApps = 2,
            codeAnalysisTruncatedApps = 1
        )

        val report = PremiumAppSecurityReportBuilder.build(summary)

        assertTrue(report.contains("점검한 사용자 앱: 12개"))
        assertTrue(report.contains("검토 신호가 있는 앱: 2개"))
        assertTrue(report.contains("복합 위험 신호: 1개 · 일반 검토 신호: 1개"))
        assertTrue(report.contains("APK DEX 정적 코드 검사 한도: 최대 8개 앱 · 전체 48 MiB"))
        assertTrue(report.contains("APK DEX 정적 코드 검사: 10개 분석 · 2개 미분석/확인 불가 · 1개 용량 제한"))
        assertTrue(report.contains("[검토 필요] Example Review"))
        assertTrue(report.contains("[높은 주의 신호] Example High"))
        assertTrue(report.contains("com.example.high"))
    }

    @Test
    fun unavailableInventoryUsesSafeFallbackMessage() {
        val report = PremiumAppSecurityReportBuilder.build(
            PremiumAppSecuritySummary(
                scannedApps = 0,
                findings = emptyList(),
                inventoryAvailable = false,
                inventoryMessage = "설치 앱 목록 권한을 확인할 수 없습니다."
            )
        )

        assertTrue(report.contains("설치 앱 목록 권한을 확인할 수 없습니다."))
        assertFalse(report.contains("점검한 사용자 앱:"))
    }

    @Test
    fun cleanInventoryShowsNoSignalMessage() {
        val report = PremiumAppSecurityReportBuilder.build(
            PremiumAppSecuritySummary(
                scannedApps = 5,
                findings = emptyList(),
                inventoryAvailable = true,
                inventoryMessage = null
            )
        )

        assertTrue(report.contains("점검한 사용자 앱: 5개"))
        assertTrue(report.contains("현재 점검 기준에 해당하는 위험 신호가 발견되지 않았습니다."))
    }
}
