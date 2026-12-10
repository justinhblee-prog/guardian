package com.guardian.adblock

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

internal data class PremiumDexCodeScanResult(
    val indicators: List<String>,
    val dexFilesScanned: Int,
    val bytesScanned: Long,
    val truncated: Boolean
)

/**
 * Read-only DEX string/API-reference triage. It does not execute, decompile,
 * modify, or upload APK contents. Findings are advisory signals, not malware verdicts.
 */
internal object PremiumDexCodeScanner {
    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48 * 1024 * 1024
    private const val MAX_APK_SPLITS = 8
    private const val MAX_DEX_ENTRIES = 64

    internal fun analyzeDexBytes(bytes: ByteArray): List<String> {
        val content = String(bytes, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
        return buildList {
            if (content.contains("dexclassloader") || content.contains("inmemorydexclassloader")) {
                add("동적 DEX 코드 로딩 API 참조")
            }
            if ((content.contains("java/lang/runtime") && content.contains("exec")) ||
                content.contains("java/lang/processbuilder")
            ) {
                add("명령 실행 또는 외부 프로세스 API 참조")
            }
            if (content.contains("android/telephony/smsmanager") &&
                content.contains("sendtextmessage")
            ) {
                add("SMS 발송 API 참조")
            }
            if (content.contains("android/accessibilityservice/accessibilityservice") ||
                content.contains("bind_accessibility_service")
            ) {
                add("접근성 서비스 API 또는 선언 참조")
            }
            if (content.contains("type_application_overlay") ||
                content.contains("system_alert_window")
            ) {
                add("화면 오버레이 API 또는 권한 참조")
            }
            if (content.contains("android/content/clipboardmanager") &&
                content.contains("getprimaryclip")
            ) {
                add("클립보드 읽기 API 참조")
            }
            if (content.contains("android/content/pm/packageinstaller") ||
                content.contains("request_install_packages")
            ) {
                add("앱 설치·패키지 변경 API 참조")
            }
            if (content.contains("java/lang/reflect/method") && content.contains("invoke")) {
                add("리플렉션 기반 동적 메서드 호출 API 참조")
            }
        }.distinct()
    }

    private fun readBounded(input: java.io.InputStream, maximum: Int): Pair<ByteArray, Boolean> {
        val output = ByteArrayOutputStream(minOf(maximum, 64 * 1024))
        val buffer = ByteArray(8192)
        var total = 0
        var truncated = false
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            val remaining = maximum - total
            if (remaining <= 0) {
                truncated = true
                break
            }
            val written = minOf(count, remaining)
            output.write(buffer, 0, written)
            total += written
            if (written < count) {
                truncated = true
                break
            }
        }
        return output.toByteArray() to truncated
    }

    private fun isDexEntry(name: String): Boolean =
        name == "classes.dex" || name.matches(Regex("classes(?:[2-9]|[1-9][0-9]+)\\.dex"))

    fun scan(
        apkPaths: List<String>,
        maxTotalBytes: Int = MAX_TOTAL_BYTES,
        maxEntryBytes: Int = MAX_ENTRY_BYTES,
        maxApkFiles: Int = MAX_APK_SPLITS
    ): PremiumDexCodeScanResult {
        val totalByteLimit = maxTotalBytes.coerceIn(1, MAX_TOTAL_BYTES)
        val entryByteLimit = maxEntryBytes.coerceIn(1, MAX_ENTRY_BYTES)
        val apkFileLimit = maxApkFiles.coerceIn(1, MAX_APK_SPLITS)
        val indicators = linkedSetOf<String>()
        var dexFilesScanned = 0
        var bytesScanned = 0L
        var truncated = false
        val allPaths = apkPaths.filter(String::isNotBlank).distinct()
        val paths = allPaths.take(apkFileLimit)
        if (allPaths.size > apkFileLimit) truncated = true
        var dexEntriesSeen = 0
        var stopScanning = false

        for (path in paths) {
            if (bytesScanned >= totalByteLimit) {
                truncated = true
                break
            }
            val file = File(path)
            if (!file.isFile) continue
            val zip = runCatching { ZipFile(file) }.getOrNull() ?: continue
            zip.use { archive ->
                val entries = archive.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory || !isDexEntry(entry.name)) continue
                    dexEntriesSeen += 1
                    if (dexEntriesSeen > MAX_DEX_ENTRIES) {
                        truncated = true
                        stopScanning = true
                        break
                    }
                    val remaining = (totalByteLimit - bytesScanned).coerceAtLeast(0L).toInt()
                    val limit = minOf(entryByteLimit, remaining)
                    if (limit <= 0) {
                        truncated = true
                        break
                    }
                    if (entry.size > limit.toLong()) truncated = true
                    val (bytes, entryTruncated) = runCatching {
                        archive.getInputStream(entry).use { readBounded(it, limit) }
                    }.getOrElse { ByteArray(0) to true }
                    if (entryTruncated) truncated = true
                    if (bytes.isEmpty()) continue
                    dexFilesScanned += 1
                    bytesScanned += bytes.size
                    indicators += analyzeDexBytes(bytes)
                }
            }
            if (stopScanning) break
        }
        return PremiumDexCodeScanResult(
            indicators = indicators.toList(),
            dexFilesScanned = dexFilesScanned,
            bytesScanned = bytesScanned,
            truncated = truncated
        )
    }
}
