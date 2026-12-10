package com.guardian.adblock

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDexCodeScannerTest {
    @Test fun cleanDexStringTableHasNoRiskSignals() {
        assertTrue(PremiumDexCodeScanner.analyzeDexBytes("android/view/View android/content/Context".toByteArray()).isEmpty())
    }

    @Test fun dynamicLoadingAndProcessExecutionReferencesAreReported() {
        val bytes = "dalvik/system/DexClassLoader java/lang/Runtime exec".toByteArray()
        val result = PremiumDexCodeScanner.analyzeDexBytes(bytes)
        assertEquals(2, result.size)
        assertTrue(result.any { it.contains("동적 DEX") })
        assertTrue(result.any { it.contains("명령 실행") })
    }

    @Test fun smsAccessibilityAndOverlayReferencesAreReported() {
        val bytes = (
            "android/telephony/SmsManager sendTextMessage " +
                "android/accessibilityservice/AccessibilityService BIND_ACCESSIBILITY_SERVICE " +
                "TYPE_APPLICATION_OVERLAY"
            ).toByteArray()
        val result = PremiumDexCodeScanner.analyzeDexBytes(bytes)
        assertTrue(result.any { it.contains("SMS 발송") })
        assertTrue(result.any { it.contains("접근성 서비스") })
        assertTrue(result.any { it.contains("오버레이") })
    }

    private fun apk(vararg entries: Pair<String, ByteArray>): File {
        val file = File.createTempFile("guardian-dex-scan", ".apk")
        file.deleteOnExit()
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    @Test fun scansDexEntriesAndIgnoresNonDexAssets() {
        val file = apk(
            "classes.dex" to "Ldalvik/system/DexClassLoader;".toByteArray(Charsets.ISO_8859_1),
            "classes10.dex" to "Landroid/telephony/SmsManager;sendTextMessage".toByteArray(Charsets.ISO_8859_1),
            "assets/readme.txt" to "ProcessBuilder".toByteArray()
        )
        val result = PremiumDexCodeScanner.scan(listOf(file.absolutePath))
        assertEquals(2, result.dexFilesScanned)
        assertTrue(result.bytesScanned > 0)
        assertTrue(result.indicators.any { it.contains("동적 DEX") })
        assertTrue(result.indicators.any { it.contains("SMS 발송") })
        assertFalse(result.indicators.any { it.contains("명령 실행") })
    }

    @Test fun enforcesPerScanByteBudgetAndReportsTruncation() {
        val file = apk("classes.dex" to ByteArray(256) { 'x'.code.toByte() })
        val result = PremiumDexCodeScanner.scan(
            listOf(file.absolutePath),
            maxTotalBytes = 32,
            maxEntryBytes = 32
        )
        assertEquals(32L, result.bytesScanned)
        assertTrue(result.truncated)
    }

    @Test fun enforcesApkFileCountBudget() {
        val first = apk("classes.dex" to "DexClassLoader".toByteArray())
        val second = apk("classes.dex" to "ProcessBuilder".toByteArray())
        val result = PremiumDexCodeScanner.scan(
            listOf(first.absolutePath, second.absolutePath),
            maxApkFiles = 1
        )
        assertEquals(1, result.dexFilesScanned)
        assertTrue(result.truncated)
    }

    @Test fun capsDexEntryCountEvenWhenEntriesAreSmall() {
        val entries = (1..65).map { index ->
            val name = if (index == 1) "classes.dex" else "classes${index}.dex"
            name to byteArrayOf(index.toByte())
        }.toTypedArray()
        val file = apk(*entries)

        val result = PremiumDexCodeScanner.scan(listOf(file.absolutePath))

        assertEquals(64, result.dexFilesScanned)
        assertTrue(result.truncated)
    }

    @Test fun invalidArchivesAndMissingPathsFailClosedWithoutCrashing() {
        val invalid = File.createTempFile("guardian-invalid-apk", ".apk").apply {
            writeText("not a zip archive")
            deleteOnExit()
        }
        val result = PremiumDexCodeScanner.scan(
            listOf(invalid.absolutePath, invalid.absolutePath + ".missing")
        )
        assertEquals(0, result.dexFilesScanned)
        assertEquals(0L, result.bytesScanned)
        assertTrue(result.indicators.isEmpty())
    }

}
