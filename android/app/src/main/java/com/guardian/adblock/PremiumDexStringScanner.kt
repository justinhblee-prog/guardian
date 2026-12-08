package com.guardian.adblock

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

internal data class PremiumDexScanResult(
    val indicators: List<String>,
    val scannedBytes: Long,
    val truncated: Boolean,
    val methodReferenceCount: Int = 0
)

/**
 * Bounded offline DEX string and method-table triage. API references are indicators only:
 * this does not decompile methods, resolve call paths, or execute APK code.
 */
internal object PremiumDexStringScanner {
    private const val MAX_TOTAL_BYTES = 32L * 1024L * 1024L
    private const val MAX_SINGLE_DEX_BYTES = 16L * 1024L * 1024L

    private data class Marker(val needle: String, val label: String)
    private val markers = listOf(
        Marker("Ldalvik/system/DexClassLoader;", "동적 코드 로딩 API 참조"),
        Marker("Ljava/lang/Runtime;", "Runtime API 클래스 참조"),
        Marker("Ljava/lang/ProcessBuilder;", "외부 프로세스 생성 API 참조"),
        Marker("Landroid/accessibilityservice/AccessibilityService;", "접근성 서비스 API 참조"),
        Marker("Landroid/telephony/SmsManager;", "SMS 전송 API 참조"),
        Marker("sendTextMessage", "SMS 전송 메서드 문자열 참조"),
        Marker("addJavascriptInterface", "WebView JavaScript 브리지 메서드 참조"),
        Marker("Landroid/content/pm/PackageInstaller;", "패키지 설치 API 참조"),
        Marker("Landroid/app/admin/DevicePolicyManager;", "기기 관리자 API 참조"),
        Marker("Landroid/media/MediaRecorder;", "미디어 녹음 API 참조"),
        Marker("Landroid/net/VpnService;", "VPN 서비스 API 참조")
    )

    fun scan(apkFile: File): PremiumDexScanResult {
        val found = linkedSetOf<String>()
        var total = 0L
        var truncated = false
        var methodReferenceCount = 0
        ZipFile(apkFile).use { zip ->
            val dexEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.matches(Regex("classes(\\d*)\\.dex")) }
                .sortedBy { it.name }
            for (entry in dexEntries) {
                if (total >= MAX_TOTAL_BYTES) {
                    truncated = true
                    break
                }
                val allowance = minOf(MAX_SINGLE_DEX_BYTES, MAX_TOTAL_BYTES - total)
                val output = ByteArrayOutputStream()
                var entryTruncated = false
                zip.getInputStream(entry).use { input ->
                    val buffer = ByteArray(8192)
                    var remaining = allowance
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                    if (remaining == 0L && input.read() >= 0) entryTruncated = true
                }
                total += output.size()
                val dexBytes = output.toByteArray()
                found += scanBytesForTest(dexBytes)
                val methodScan = PremiumDexMethodReferenceScanner.scan(dexBytes)
                methodReferenceCount += methodScan.methodReferenceCount
                found += methodScan.indicators
                if (methodScan.truncated) truncated = true
                if (entryTruncated) {
                    truncated = true
                    if (total >= MAX_TOTAL_BYTES) break
                }
            }
        }
        return PremiumDexScanResult(found.toList(), total, truncated, methodReferenceCount)
    }

    internal fun scanBytesForTest(bytes: ByteArray): List<String> {
        val text = String(bytes, Charsets.ISO_8859_1)
        return markers.filter { text.contains(it.needle) }.map { it.label }
    }
}
