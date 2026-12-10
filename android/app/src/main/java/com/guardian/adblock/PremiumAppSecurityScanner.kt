package com.guardian.adblock

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

internal enum class PremiumAppRiskLevel { REVIEW, HIGH_SIGNAL }

internal data class PremiumAppSecurityInput(
    val packageName: String,
    val appLabel: String,
    val isSystemApp: Boolean,
    val isDebuggable: Boolean,
    val targetSdkVersion: Int,
    val installerPackageName: String?,
    val requestedPermissions: Set<String>,
    val hasSigningCertificate: Boolean,
    val codeIndicators: List<String> = emptyList()
)

internal data class PremiumAppSecurityFinding(
    val packageName: String,
    val appLabel: String,
    val level: PremiumAppRiskLevel,
    val indicators: List<String>
)

internal data class PremiumAppSecuritySummary(
    val scannedApps: Int,
    val findings: List<PremiumAppSecurityFinding>,
    val inventoryAvailable: Boolean,
    val inventoryMessage: String?,
    val codeAnalyzedApps: Int = 0,
    val codeAnalysisSkippedApps: Int = 0,
    val codeAnalysisTruncatedApps: Int = 0
)

/**
 * Privacy-preserving installed-app metadata triage plus a strictly bounded,
 * read-only DEX string/API-reference pass for a small set of higher-risk apps.
 *
 * This is not antivirus: it does not execute or decompile APK code, modify files,
 * or upload package/code contents. It combines explainable metadata and static
 * reference signals, with a fixed per-report APK/byte budget.
 */
internal object PremiumAppSecurityScanner {
    private const val REQUEST_INSTALL_PACKAGES = "android.permission.REQUEST_INSTALL_PACKAGES"
    private const val SYSTEM_ALERT_WINDOW = "android.permission.SYSTEM_ALERT_WINDOW"
    private const val READ_SMS = "android.permission.READ_SMS"
    private const val RECEIVE_SMS = "android.permission.RECEIVE_SMS"
    private const val READ_CALL_LOG = "android.permission.READ_CALL_LOG"
    private const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"
    // Bound the entire installed-app DEX pass to 8 user APKs / 48 MiB per report.
    private const val MAX_CODE_SCAN_APPS = 8
    private const val MAX_CODE_SCAN_BYTES_PER_APP = 6 * 1024 * 1024

    fun analyze(input: PremiumAppSecurityInput): PremiumAppSecurityFinding? {
        if (input.isSystemApp) return null
        val permissions = input.requestedPermissions
        val hasSmsAccess = READ_SMS in permissions || RECEIVE_SMS in permissions
        val installAndOverlay = REQUEST_INSTALL_PACKAGES in permissions &&
            SYSTEM_ALERT_WINDOW in permissions
        val smsAndOverlay = hasSmsAccess && SYSTEM_ALERT_WINDOW in permissions
        val sensitivePermission = hasSmsAccess || READ_CALL_LOG in permissions ||
            RECORD_AUDIO in permissions || REQUEST_INSTALL_PACKAGES in permissions ||
            SYSTEM_ALERT_WINDOW in permissions

        val indicators = buildList {
            if (installAndOverlay) add("앱 설치 요청과 화면 오버레이 권한을 함께 요청합니다.")
            if (smsAndOverlay) add("SMS 접근과 화면 오버레이 권한을 함께 요청합니다.")
            if (input.isDebuggable) add("설치된 앱에 디버그 가능 플래그가 설정되어 있습니다.")
            if (input.targetSdkVersion in 1..25) add("오래된 Android 대상 API(${input.targetSdkVersion})를 사용합니다.")
            if (input.installerPackageName.isNullOrBlank() && sensitivePermission) {
                add("민감 권한이 있지만 설치 출처를 확인할 수 없습니다.")
            }
            if (!input.hasSigningCertificate) add("패키지 서명 인증서 정보를 확인할 수 없습니다.")
            addAll(input.codeIndicators)
        }
        if (indicators.isEmpty()) return null
        return PremiumAppSecurityFinding(
            packageName = input.packageName,
            appLabel = input.appLabel,
            level = if ((installAndOverlay && hasSmsAccess) ||
                (input.codeIndicators.any { it.contains("SMS 발송") } &&
                    input.codeIndicators.any { it.contains("접근성 서비스") } &&
                    input.codeIndicators.any { it.contains("동적 DEX") || it.contains("명령 실행") })
            ) {
                PremiumAppRiskLevel.HIGH_SIGNAL
            } else {
                PremiumAppRiskLevel.REVIEW
            },
            indicators = indicators
        )
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(packageManager: PackageManager, packageName: String): PackageInfo {
        val permissionFlag = PackageManager.GET_PERMISSIONS
        val signingFlag = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val flags = permissionFlag or signingFlag
        return if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            packageManager.getPackageInfo(packageName, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun hasSigningCertificate(info: PackageInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners?.isNotEmpty() == true
        } else {
            info.signatures?.isNotEmpty() == true
        }

    private fun installerPackageName(packageManager: PackageManager, packageName: String): String? =
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { packageManager.getInstallSourceInfo(packageName).installingPackageName }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            runCatching { packageManager.getInstallerPackageName(packageName) }.getOrNull()
        }

    private data class AppCandidate(
        val packageName: String,
        val label: String,
        val info: PackageInfo,
        val applicationInfo: ApplicationInfo
    )

    private fun codeScanPriority(info: PackageInfo): Int {
        val permissions = info.requestedPermissions.orEmpty().toSet()
        val hasSms = READ_SMS in permissions || RECEIVE_SMS in permissions
        return (if (hasSms) 4 else 0) +
            (if (SYSTEM_ALERT_WINDOW in permissions) 3 else 0) +
            (if (REQUEST_INSTALL_PACKAGES in permissions) 3 else 0) +
            (if (READ_CALL_LOG in permissions) 2 else 0) +
            (if (RECORD_AUDIO in permissions) 1 else 0)
    }

    fun scan(context: Context): PremiumAppSecuritySummary {
        val inventory = InstalledAppInventory.load(context)
        if (!inventory.installedQuerySucceeded && inventory.apps.isEmpty()) {
            return PremiumAppSecuritySummary(
                scannedApps = 0,
                findings = emptyList(),
                inventoryAvailable = false,
                inventoryMessage = inventory.statusMessage()
            )
        }
        val packageManager = context.packageManager
        val candidates = inventory.apps.mapNotNull { (packageName, label) ->
            // Do not report Guardian itself for the scanner APIs it necessarily contains.
            if (packageName == context.packageName) return@mapNotNull null
            val info = runCatching { packageInfo(packageManager, packageName) }.getOrNull()
                ?: return@mapNotNull null
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) return@mapNotNull null
            AppCandidate(packageName, label, info, appInfo)
        }
        val codeScanPackages = candidates
            .sortedWith(compareByDescending<AppCandidate> { codeScanPriority(it.info) }
                .thenBy { it.label.lowercase() })
            .take(MAX_CODE_SCAN_APPS)
            .map { it.packageName }
            .toSet()

        var codeAnalyzed = 0
        var codeSkipped = 0
        var codeTruncated = 0
        val findings = candidates.mapNotNull { candidate ->
            val info = candidate.info
            val appInfo = candidate.applicationInfo
            val codeScan = if (candidate.packageName in codeScanPackages) {
                val apkPaths = buildList<String> {
                    appInfo.sourceDir?.takeIf(String::isNotBlank)?.let(::add)
                    appInfo.splitSourceDirs.orEmpty().filter(String::isNotBlank).forEach(::add)
                }
                PremiumDexCodeScanner.scan(
                    apkPaths = apkPaths,
                    maxTotalBytes = MAX_CODE_SCAN_BYTES_PER_APP,
                    maxEntryBytes = MAX_CODE_SCAN_BYTES_PER_APP
                )
            } else {
                null
            }
            if ((codeScan?.dexFilesScanned ?: 0) > 0) codeAnalyzed += 1 else codeSkipped += 1
            if (codeScan?.truncated == true) codeTruncated += 1
            analyze(
                PremiumAppSecurityInput(
                    packageName = candidate.packageName,
                    appLabel = candidate.label,
                    isSystemApp = false,
                    isDebuggable = appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                    targetSdkVersion = appInfo.targetSdkVersion,
                    installerPackageName = installerPackageName(packageManager, candidate.packageName),
                    requestedPermissions = info.requestedPermissions.orEmpty().toSet(),
                    hasSigningCertificate = hasSigningCertificate(info),
                    codeIndicators = codeScan?.indicators.orEmpty()
                )
            )
        }.sortedWith(
            compareByDescending<PremiumAppSecurityFinding> { it.level == PremiumAppRiskLevel.HIGH_SIGNAL }
                .thenBy { it.appLabel.lowercase() }
        )
        return PremiumAppSecuritySummary(
            scannedApps = candidates.size,
            findings = findings,
            inventoryAvailable = true,
            inventoryMessage = inventory.statusMessage(),
            codeAnalyzedApps = codeAnalyzed,
            codeAnalysisSkippedApps = codeSkipped,
            codeAnalysisTruncatedApps = codeTruncated
        )
    }
}
