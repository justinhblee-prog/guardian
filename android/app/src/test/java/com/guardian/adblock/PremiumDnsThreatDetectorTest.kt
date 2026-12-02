package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDnsThreatDetectorTest {
    @Test fun ordinaryDnsDomainHasNoThreatSignal() {
        assertNull(PremiumDnsThreatDetector.analyze("example.com", blocked = false, forwarded = true))
    }

    @Test fun adAndTrackerBlocksDoNotBecomeThreatAlerts() {
        assertNull(PremiumDnsThreatDetector.analyze("ads.doubleclick.net", blocked = true, forwarded = false))
        assertNull(PremiumDnsThreatDetector.analyze("metrics.analytics.example", blocked = true, forwarded = false))
    }

    @Test fun otherFilterBlockIsRecordedAsReviewNotMalwareVerdict() {
        val result = PremiumDnsThreatDetector.analyze("malware-test.example", blocked = true, forwarded = false)
        assertEquals(PremiumDnsThreatLevel.REVIEW, result?.level)
        assertTrue(result!!.indicators.any { it.contains("차단 규칙") })
    }

    @Test fun brandImpersonationGetsHighSignal() {
        val result = PremiumDnsThreatDetector.analyze("paypal-login-attacker.example", blocked = false, forwarded = true)
        assertEquals(PremiumDnsThreatLevel.HIGH, result?.level)
        assertTrue(result!!.indicators.any { it.contains("브랜드명") })
    }

    @Test fun punycodeCombinedWithCredentialKeywordGetsHighSignal() {
        val result = PremiumDnsThreatDetector.analyze("xn--account-login.example", blocked = false, forwarded = true)
        assertEquals(PremiumDnsThreatLevel.HIGH, result?.level)
        assertTrue(result!!.indicators.any { it.contains("Punycode") })
    }

    @Test fun officialBrandDomainIsNotMarkedAsImpersonation() {
        val result = PremiumDnsThreatDetector.analyze("login.paypal.com", blocked = false, forwarded = true)
        assertFalse(result?.indicators.orEmpty().any { it.contains("브랜드명") })
    }
}
