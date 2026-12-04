package com.guardian.adblock

import org.junit.Assert.assertEquals
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDexStringScannerTest {
    @Test fun detectsSensitiveApiReferencesInDexStrings() {
        val bytes = "Ldalvik/system/DexClassLoader;\u0000Ljava/lang/ProcessBuilder;".toByteArray(Charsets.ISO_8859_1)
        val findings = PremiumDexStringScanner.scanBytesForTest(bytes)
        assertTrue(findings.contains("동적 코드 로딩 API 참조"))
        assertTrue(findings.contains("외부 프로세스 생성 API 참조"))
    }

    @Test fun ordinaryStringsDoNotCreateFindings() {
        assertTrue(PremiumDexStringScanner.scanBytesForTest("ordinary application string".toByteArray()).isEmpty())
    }

    @Test fun scansDexEntriesFromApkArchive() {
        val apk = File.createTempFile("guardian-dex-scan-", ".apk")
        try {
            ZipOutputStream(FileOutputStream(apk)).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write("Ldalvik/system/DexClassLoader;".toByteArray(Charsets.ISO_8859_1))
                zip.closeEntry()
            }
            val result = PremiumDexStringScanner.scan(apk)
            assertEquals(1, result.indicators.size)
            assertTrue(result.indicators.contains("동적 코드 로딩 API 참조"))
            assertTrue(result.scannedBytes > 0)
            assertTrue(!result.truncated)
        } finally {
            apk.delete()
        }
    }
}
