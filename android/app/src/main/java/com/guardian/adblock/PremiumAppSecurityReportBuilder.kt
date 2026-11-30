package com.guardian.adblock

/** Formats on-device app metadata findings without uploading package or permission data. */
internal object PremiumAppSecurityReportBuilder {
    fun build(summary: PremiumAppSecuritySummary): String = buildString {
        appendLine("Guardian PRO · 설치 앱 보안 위험 신호 점검")
        if (!summary.inventoryAvailable) {
            appendLine(summary.inventoryMessage ?: "설치 앱 목록을 확인하지 못했습니다.")
        } else {
            appendLine("점검한 사용자 앱: ${summary.scannedApps}개")
            appendLine("검토 신호가 있는 앱: ${summary.findings.size}개")
            val high = summary.findings.count { it.level == PremiumAppRiskLevel.HIGH_SIGNAL }
            appendLine("복합 위험 신호: ${high}개 · 일반 검토 신호: ${summary.findings.size - high}개")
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
                    appendLine("나머지 ${summary.findings.size - 15}개 항목은 목록에서 생략했습니다.")
                }
            }
            summary.inventoryMessage?.let { appendLine(it) }
        }
        appendLine()
        append(
            "이 검사는 설치 앱의 권한·설치 출처·대상 API·서명 메타데이터를 기기 안에서 확인하는 휴리스틱입니다. " +
                "APK 코드를 실행·분해하거나 외부 서버로 전송하지 않으며, 악성코드 확정 판정이나 실시간 차단을 제공하지 않습니다. " +
                "위험 신호는 앱을 삭제하라는 판정이 아닙니다."
        )
    }
}
