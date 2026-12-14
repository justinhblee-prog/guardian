package com.guardian.adblock

/** User-facing result text for administrator license actions. */
internal object AdminLicenseActionFeedback {
    const val EMAIL_SENDING = "라이선스 이메일을 발송하고 있습니다."
    const val REISSUE_SENDING = "기존 키를 정지하고 새 라이선스를 발급하고 있습니다."
    const val REVOKE_SENDING = "라이선스를 정지하고 있습니다."

    fun emailSent(recipient: String): String =
        "발송 완료 · $recipient\n메일함에서 Guardian 라이선스 키를 확인해 주세요."

    fun emailFailed(reason: String): String =
        "발송 실패 · " + reason.ifBlank { "서버 발송 상태를 확인하세요." }

    fun reissueResult(emailSent: Boolean, recipient: String, reason: String): String =
        if (emailSent) {
            "새 라이선스 발급 및 이메일 발송 완료 · $recipient"
        } else {
            "새 라이선스 발급 완료 · 이메일 발송 실패 (" +
                reason.ifBlank { "확인 필요" } + ")"
        }

    fun revokeFailed(reason: String): String =
        "라이선스 정지 실패: " + reason
}
