package com.guardian.adblock

internal data class PremiumApkMetadata(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val requestedPermissions: List<String>,
    val debuggable: Boolean,
    val testOnly: Boolean,
    val signerSha256: List<String>
)

internal enum class ApkRiskLevel { LOW, REVIEW, HIGH }

internal data class PremiumApkRiskResult(
    val level: ApkRiskLevel,
    val indicators: List<String>,
    val packageName: String,
    val versionName: String?,
    val signerSha256: List<String>,
    val requestedPermissionCount: Int
)

/**
 * Offline APK manifest/signing metadata triage.
 * This does not decompile or execute code and cannot certify an APK as safe or malicious.
 */
internal object PremiumApkRiskScanner {
    private val highRiskPermissions = setOf(
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.BIND_ACCESSIBILITY_SERVICE",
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
        val high = permissions.intersect(highRiskPermissions)
        val review = permissions.intersect(reviewPermissions)
        if (high.isNotEmpty()) indicators += "민감 권한 요청: " + high.sorted().joinToString(", ")
        if (review.isNotEmpty()) indicators += "추가 확인이 필요한 권한: " + review.sorted().joinToString(", ")
        if (metadata.debuggable) indicators += "디버그 가능한 APK로 표시되어 있습니다."
        if (metadata.testOnly) indicators += "테스트 전용 APK로 표시되어 있습니다."
        if (metadata.signerSha256.isEmpty()) indicators += "서명 인증서 지문을 확인하지 못했습니다."
        val level = when {
            high.isNotEmpty() || metadata.debuggable || metadata.testOnly || metadata.signerSha256.isEmpty() -> ApkRiskLevel.HIGH
            review.isNotEmpty() -> ApkRiskLevel.REVIEW
            else -> ApkRiskLevel.LOW
        }
        return PremiumApkRiskResult(
            level = level,
            indicators = indicators,
            packageName = metadata.packageName,
            versionName = metadata.versionName,
            signerSha256 = metadata.signerSha256,
            requestedPermissionCount = permissions.size
        )
    }
}
