package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDexStringScannerTest {
    @Test fun detectsSensitiveApiReferencesInDexStrings() {
        val bytes = "Ldalvik/system/DexClassLoader;\u0000Ljava/lang/Runtime;->exec".toByteArray(Charsets.ISO_8859_1)
        val findings = PremiumDexStringScanner.scanBytesForTest(bytes)
        assertTrue(findings.contains("동적 코드 로딩 API 참조"))
        assertTrue(findings.contains("프로세스 명령 실행 API 참조"))
    }

    @Test fun ordinaryStringsDoNotCreateFindings() {
        assertTrue(PremiumDexStringScanner.scanBytesForTest("ordinary application string".toByteArray()).isEmpty())
    }
}
