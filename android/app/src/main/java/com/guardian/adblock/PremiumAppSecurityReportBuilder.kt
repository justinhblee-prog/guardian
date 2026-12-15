package com.guardian.adblock

/** Formats on-device app metadata findings without uploading package or permission data. */
internal object PremiumAppSecurityReportBuilder {
    fun build(summary: PremiumAppSecuritySummary): String = buildString {
        appendLine("Guardian PRO · 설치 앱 보안 위험 신호 점검")
        if (!summary.inventoryAvailable) {
            appendLine(summary.inventoryMessage ?: "설치 앱 목록을 확인하지 못했습니다.")
        } else {
            appendLine("점검한 사용자 앱: ${DnsStatsNumberFormatter.format(summary.scannedApps.toLong())}개")
            appendLine("검토 신호가 있는 앱: ${DnsStatsNumberFormatter.format(summary.findings.size.toLong())}개")
            val high = summary.findings.count { it.level == PremiumAppRiskLevel.HIGH_SIGNAL }
            appendLine("복합 위험 신호: ${DnsStatsNumberFormatter.format(high.toLong())}개 · 일반 검토 신호: ${DnsStatsNumberFormatter.format((summary.findings.size - high).toLong())}개")
            appendLine("APK DEX 정적 코드 검사 한도: 최대 8개 앱 · 전체 48 MiB")
            appendLine(
                "APK DEX 정적 코드 검사: ${summary.codeAnalyzedApps}개 분석 · " +
                    "${summary.codeAnalysisSkippedApps}개 미분석/확인 불가 · ${summary.codeAnalysisTruncatedApps}개 용량 제한"
            )
            appendLine()
            if (summary.findings.isEmpty()) {
                appendLine("현재 점검 기준에 해당하는 위험 신호가 발견되지 않았습니다.")
            } else {
                summary.findings.take(15).forEach { finding ->
                    val level = if (finding.level == PremiumAppRiskLevel.HIGH_SIGNAL) "높은 주의 신호" else "검토 필요"
                    appendLine("[$level] ${finding.appLabel}")
                    appendLine(finding.packageName)
                    finding.indicators.forEach { appendLine("• $it") }
                    appendLine()
                }
                if (summary.findings.size > 15) {
                    appendLine("나머지 ${DnsStatsNumberFormatter.format((summary.findings.size - 15).toLong())}개 항목은 목록에서 생략했습니다.")
                }
            }
            summary.inventoryMessage?.let { appendLine(it) }
        }
        appendLine()
        append(
            "이 검사는 설치 앱의 권한·설치 출처·대상 API·서명 메타데이터와 APK DEX의 알려진 고위험 API 참조를 기기 안에서 정적으로 확인합니다. " +
                "코드를 실행하거나 역컴파일하지 않고, APK 내용이나 앱 식별자를 외부 서버로 전송하지 않습니다. " +
                "휴리스틱 검토 신호이며 악성코드 확정 판정이나 앱 실행 차단을 의미하지 않습니다."
        )
    }
}
