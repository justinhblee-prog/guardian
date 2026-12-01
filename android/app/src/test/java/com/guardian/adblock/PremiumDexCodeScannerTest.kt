package com.guardian.adblock

import org.junit.Assert.assertEquals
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
}
