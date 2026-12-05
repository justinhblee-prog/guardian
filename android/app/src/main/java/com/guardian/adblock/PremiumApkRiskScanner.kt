package com.guardian.adblock

internal data class PremiumApkMetadata(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val requestedPermissions: List<String>,
    val debuggable: Boolean,
    val testOnly: Boolean,
    val signerSha256: List<String>,
    val targetSdk: Int = 0,
    val usesCleartextTraffic: Boolean = false,
    val exportedUnprotectedComponentCount: Int = 0,
    val dexIndicators: List<String> = emptyList(),
    val dexScanTruncated: Boolean = false
)

internal enum class ApkRiskLevel { LOW, REVIEW, HIGH }

internal data class PremiumApkRiskResult(
    val level: ApkRiskLevel,
    val indicators: List<String>,
    val packageName: String,
    val versionName: String?,
    val signerSha256: List<String>,
    val requestedPermissionCount: Int,
    val riskScore: Int
)

/** Offline APK manifest/signing and bounded DEX-string triage. */
internal object PremiumApkRiskScanner {
    private val highRiskPermissions = setOf(
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.READ_SMS",
        "android.permission.RECEIVE_SMS",
        "android.permission.SEND_SMS",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG",
        "android.permission.PROCESS_OUTGOING_CALLS",
        "android.permission.RECORD_AUDIO"
    )
    private val reviewPermissions = setOf(
        "android.permission.READ_CONTACTS",
        "android.permission.WRITE_CONTACTS",
        "android.permission.READ_PHONE_STATE",
        "android.permission.CALL_PHONE",
        "android.permission.CAMERA",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.REQUEST_DELETE_PACKAGES",
        "android.permission.RECEIVE_BOOT_COMPLETED"
    )

    fun analyze(metadata: PremiumApkMetadata): PremiumApkRiskResult {
        val permissions = metadata.requestedPermissions.toSet()
        val indicators = mutableListOf<String>()
        var score = 0
        val high = permissions.intersect(highRiskPermissions)
        val review = permissions.intersect(reviewPermissions)
        if (high.isNotEmpty()) {
            indicators += "민감 권한 요청: " + high.sorted().joinToString(", ")
            score += (high.size * 18).coerceAtMost(45)
        }
        if (review.isNotEmpty()) {
            indicators += "추가 확인이 필요한 권한: " + review.sorted().joinToString(", ")
            score += (review.size * 7).coerceAtMost(28)
        }
        if (permissions.contains("android.permission.REQUEST_INSTALL_PACKAGES") &&
            permissions.contains("android.permission.SYSTEM_ALERT_WINDOW")) {
            indicators += "앱 설치 권한과 화면 오버레이 권한을 함께 요청합니다."
            score += 20
        }
        if (permissions.contains("android.permission.READ_SMS") &&
            permissions.contains("android.permission.RECEIVE_SMS") &&
            permissions.contains("android.permission.SEND_SMS")) {
            indicators += "SMS 읽기·수신·전송 권한을 모두 요청합니다."
            score += 20
        }
        if (permissions.contains("android.permission.ACCESS_FINE_LOCATION") &&
            permissions.contains("android.permission.RECORD_AUDIO")) {
            indicators += "정밀 위치와 마이크 권한을 함께 요청합니다."
            score += 15
        }
        if (metadata.usesCleartextTraffic) {
            indicators += "암호화되지 않은 HTTP 통신 허용 플래그가 설정되어 있습니다."
            score += 12
        }
        if (metadata.exportedUnprotectedComponentCount > 0) {
            indicators += "외부에 노출되고 별도 권한으로 보호되지 않는 구성요소: ${metadata.exportedUnprotectedComponentCount}개"
            score += (metadata.exportedUnprotectedComponentCount * 8).coerceAtMost(24)
        }
        if (metadata.targetSdk in 1..27) {
            indicators += "오래된 Android targetSdk(${metadata.targetSdk})를 사용합니다."
            score += 10
        }
        if (metadata.dexIndicators.isNotEmpty()) {
            indicators += metadata.dexIndicators.map { "DEX 코드 문자열 참조: $it" }
            score += (metadata.dexIndicators.size * 8).coerceAtMost(24)
        }
        if (metadata.dexScanTruncated) {
            indicators += "DEX 검사 용량 한도에 도달해 일부 코드 문자열을 검사하지 못했습니다."
            // An incomplete scan must never be presented as a clean LOW result.
            score += 7
        }
        if (metadata.debuggable) {
            indicators += "디버그 가능한 APK로 표시되어 있습니다."
            score += 35
        }
        if (metadata.testOnly) {
            indicators += "테스트 전용 APK로 표시되어 있습니다."
            score += 35
        }
        if (metadata.signerSha256.isEmpty()) {
            indicators += "서명 인증서 지문을 확인하지 못했습니다."
            score += 40
        }
        val level = when {
            metadata.debuggable || metadata.testOnly || metadata.signerSha256.isEmpty() ||
                high.isNotEmpty() || score >= 55 -> ApkRiskLevel.HIGH
            score >= 7 -> ApkRiskLevel.REVIEW
            else -> ApkRiskLevel.LOW
        }
        return PremiumApkRiskResult(
            level, indicators, metadata.packageName, metadata.versionName,
            metadata.signerSha256, permissions.size, score.coerceAtMost(100)
        )
    }
}
