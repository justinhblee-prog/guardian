package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class AdminLicenseActionFeedbackTest {
    @Test fun emailDeliveryHasVisibleSendingAndSuccessMessages() {
        assertEquals("라이선스 이메일을 발송하고 있습니다.", AdminLicenseActionFeedback.EMAIL_SENDING)
        assertEquals(
            "발송 완료 · admin@example.com\n메일함에서 Guardian 라이선스 키를 확인해 주세요.",
            AdminLicenseActionFeedback.emailSent("admin@example.com")
        )
    }

    @Test fun emailDeliveryFailureNeverLooksLikeSuccess() {
        assertEquals(
            "발송 실패 · smtp_not_configured",
            AdminLicenseActionFeedback.emailFailed("smtp_not_configured")
        )
        assertEquals(
            "발송 실패 · 서버 발송 상태를 확인하세요.",
            AdminLicenseActionFeedback.emailFailed("")
        )
    }

    @Test fun reissueAndRevokeExposeTheirActualOutcome() {
        assertEquals(
            "새 라이선스 발급 및 이메일 발송 완료 · admin@example.com",
            AdminLicenseActionFeedback.reissueResult(true, "admin@example.com", "")
        )
        assertEquals(
            "새 라이선스 발급 완료 · 이메일 발송 실패 (delivery_failed)",
            AdminLicenseActionFeedback.reissueResult(false, "admin@example.com", "delivery_failed")
        )
        assertEquals(
            "라이선스 정지 실패: 권한이 없습니다.",
            AdminLicenseActionFeedback.revokeFailed("권한이 없습니다.")
        )
    }
}
