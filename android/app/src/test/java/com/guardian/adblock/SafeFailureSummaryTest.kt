package com.guardian.adblock

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SafeFailureSummaryTest {
    @Test fun neverExposesRawMessagesAddressesOrPaths() {
        val error = IOException("connect to 192.0.2.4 failed at /data/user/0/app/private")
        val detail = SafeFailureSummary.describe(error)
        assertEquals("네트워크 또는 입출력 오류", detail)
        assertFalse(detail.contains("192.0.2.4"))
        assertFalse(detail.contains("/data/"))
    }

    @Test fun classifiesNetworkFailuresAndWrappedCauses() {
        assertEquals("NETWORK_TIMEOUT", SafeFailureSummary.codeFor(SocketTimeoutException("https://secret.invalid")))
        assertEquals("DNS_RESOLUTION_FAILED", SafeFailureSummary.codeFor(UnknownHostException("private-host")))
        assertEquals(
            "TLS_FAILURE",
            SafeFailureSummary.codeFor(IllegalStateException("wrapped secret", SSLException("certificate path")))
        )
    }

    @Test fun handlesCyclicCauseChainsWithoutLooping() {
        val first = IllegalStateException("private detail")
        val second = IOException("private path")
        first.initCause(second)
        second.initCause(first)
        assertEquals("IO_FAILURE", SafeFailureSummary.codeFor(first))
    }


    @Test fun classifiesAdminJwtVerificationHttpFailuresSeparatelyFromProtectionState() {
        assertEquals("ADMIN_AUTH_FAILED", SafeFailureSummary.codeFor(GuardianAdminApiException(401, "private server detail")))
        assertEquals("ADMIN_AUTH_FAILED", SafeFailureSummary.codeFor(GuardianAdminApiException(403, "private server detail")))
        assertEquals("ADMIN_RATE_LIMITED", SafeFailureSummary.codeFor(GuardianAdminApiException(429, "private server detail")))
        assertEquals("ADMIN_SERVER_ERROR", SafeFailureSummary.codeFor(GuardianAdminApiException(503, "private server detail")))
        assertEquals("관리자 인증 정보가 올바르지 않습니다", SafeFailureSummary.describe(GuardianAdminApiException(403, "private server detail")))
        assertEquals("관리자 서버에서 일시적인 오류가 발생했습니다", SafeFailureSummary.describe(GuardianAdminApiException(503, "private server detail")))
    }

    @Test fun adminSessionStorageFailuresNeverMasqueradeAsProtectionEngineFailures() {
        val stages = listOf("keystore_encryption", "preferences_prepare", "preferences_commit", "legacy_preferences_cleanup")
        stages.forEach { stage ->
            val error = GuardianAdminSessionStorageException(stage, IllegalStateException("private storage detail"))
            assertEquals("ADMIN_SESSION_STORAGE_FAILED", SafeFailureSummary.codeFor(error))
            assertEquals(
                "관리자 로그인은 확인됐지만 기기 내 세션 저장에 실패했습니다",
                SafeFailureSummary.describe(error)
            )
        }
    }

    @Test fun wrappedAdminSessionStorageFailureKeepsItsSpecificClassification() {
        val wrapped = IllegalStateException("generic wrapper", GuardianAdminSessionStorageException("preferences_commit"))
        assertEquals("ADMIN_SESSION_STORAGE_FAILED", SafeFailureSummary.codeFor(wrapped))
    }

    @Test fun administratorOtpStagesHaveDistinctSafeFailureCodesAndMessages() {
        val cases = listOf(
            GuardianAdminAuthStage.CONFIG_DISCOVERY to ("ADMIN_AUTH_CONFIG_FAILED" to "관리자 인증 서버 설정 조회에 실패했습니다"),
            GuardianAdminAuthStage.OTP_SEND to ("ADMIN_OTP_SEND_FAILED" to "관리자 로그인 코드 발송에 실패했습니다"),
            GuardianAdminAuthStage.OTP_VERIFICATION to ("ADMIN_OTP_VERIFY_FAILED" to "이메일 관리자 인증 코드 확인에 실패했습니다"),
            GuardianAdminAuthStage.SESSION_COOKIE to ("ADMIN_SESSION_COOKIE_FAILED" to "관리자 로그인 세션을 받지 못했습니다"),
            GuardianAdminAuthStage.TOKEN_EXCHANGE to ("ADMIN_TOKEN_EXCHANGE_FAILED" to "관리자 로그인 세션 토큰 발급에 실패했습니다"),
            GuardianAdminAuthStage.ACCESS_TOKEN_VALIDATION to ("ADMIN_ACCESS_TOKEN_INVALID" to "관리자 로그인 세션 토큰이 올바르지 않습니다"),
            GuardianAdminAuthStage.SERVER_VERIFICATION to ("ADMIN_SERVER_VERIFY_FAILED" to "Guardian 서버의 관리자 인증 확인에 실패했습니다"),
            GuardianAdminAuthStage.ADMIN_ROLE_CHECK to ("ADMIN_ROLE_DENIED" to "해당 계정에 Guardian 관리자 권한이 없습니다")
        )
        cases.forEach { (stage, expected) ->
            val failure = GuardianAdminAuthException(stage, IllegalStateException("private detail"))
            assertEquals(expected.first, SafeFailureSummary.codeFor(failure))
            assertEquals(expected.second, SafeFailureSummary.describe(failure))
            assertEquals(stage.id, SafeFailureSummary.adminAuthStage(failure))
            assertFalse(SafeFailureSummary.describe(failure).contains("private detail"))
        }
    }

    @Test fun authFailureDiagnosticsRetainHttpStatusWithoutExposingResponseText() {
        val failure = GuardianAdminAuthException(
            GuardianAdminAuthStage.SERVER_VERIFICATION,
            GuardianAdminApiException(403, "private response detail")
        )
        assertEquals(403, SafeFailureSummary.adminAuthHttpStatus(failure))
        assertEquals("server_verification", SafeFailureSummary.adminAuthStage(failure))
        assertEquals("GuardianAdminAuthException -> GuardianAdminApiException", SafeFailureSummary.diagnosticTypeChain(failure))
        assertFalse(SafeFailureSummary.describe(failure).contains("private response detail"))
    }

    @Test fun sessionStorageStageRemainsMoreSpecificThanAuthenticationStage() {
        val storage = GuardianAdminSessionStorageException("preferences_commit", IllegalStateException("private"))
        assertEquals("ADMIN_SESSION_STORAGE_FAILED", SafeFailureSummary.codeFor(storage))
        assertEquals("session_storage:preferences_commit", SafeFailureSummary.adminAuthStage(storage))
    }

    @Test fun operationScopedErrorsNeverMislabelGenericStateAsProtectionEngineFailure() {
        val generic = IllegalStateException("private detail")
        assertEquals(
            "관리자 인증 처리 중 예기치 않은 오류가 발생했습니다",
            SafeFailureSummary.describeForOperation(generic, "관리자 인증 처리 중 예기치 않은 오류가 발생했습니다")
        )
        assertEquals(
            "개발 업데이트 처리 중 예기치 않은 오류가 발생했습니다",
            SafeFailureSummary.describeForOperation(generic, "개발 업데이트 처리 중 예기치 않은 오류가 발생했습니다")
        )
        val stageFailure = GuardianAdminAuthException(
            GuardianAdminAuthStage.SERVER_VERIFICATION,
            IllegalStateException("private detail")
        )
        assertEquals(
            "Guardian 서버의 관리자 인증 확인에 실패했습니다",
            SafeFailureSummary.describeForOperation(stageFailure, "관리자 인증 처리 중 예기치 않은 오류가 발생했습니다")
        )
    }


    @Test fun licenseActivationFailuresIdentifyTheFailingStageWithoutExposingCauses() {
        val cases = listOf(
            LicenseActivationFailureException("verifier_key_configuration", IllegalArgumentException("private key")),
            LicenseActivationFailureException("server_response_json", IllegalArgumentException("private response")),
            LicenseActivationFailureException("server_token_missing", IllegalArgumentException("private response")),
            LicenseActivationFailureException("token_signature_verification", IllegalArgumentException("private signature"))
        )
        val expectedCodes = listOf(
            "LICENSE_VERIFIER_KEY_INVALID",
            "LICENSE_SERVER_RESPONSE_INVALID",
            "LICENSE_SERVER_TOKEN_MISSING",
            "LICENSE_TOKEN_SIGNATURE_INVALID"
        )
        val expectedMessages = listOf(
            "앱의 라이선스 검증 공개키 설정 오류",
            "라이선스 서버 응답 형식 오류",
            "서버가 서명된 라이선스 토큰을 반환하지 않았습니다",
            "서버 라이선스 서명 검증 실패"
        )
        cases.forEachIndexed { index, error ->
            assertEquals(expectedCodes[index], SafeFailureSummary.codeFor(error))
            assertEquals(expectedMessages[index], SafeFailureSummary.describe(error))
            assertFalse(SafeFailureSummary.describe(error).contains("private"))
        }
    }

    @Test fun licenseApiHttpFailuresAreNotMisclassifiedAsGenericIoErrors() {
        assertEquals("LICENSE_KEY_REJECTED", SafeFailureSummary.codeFor(LicenseApiException(403, "private")))
        assertEquals("LICENSE_RATE_LIMITED", SafeFailureSummary.codeFor(LicenseApiException(429, "private")))
        assertEquals("LICENSE_SERVER_ERROR", SafeFailureSummary.codeFor(LicenseApiException(503, "private")))
        assertEquals("라이선스 키가 유효하지 않거나 만료·정지되었습니다", SafeFailureSummary.describe(LicenseApiException(403, "private")))
    }

    @Test fun unknownLegacyOrArbitraryCodeIsGeneric() {
        assertEquals("원인을 안전하게 분류할 수 없는 오류", SafeFailureSummary.describeCode("https://token.invalid/key"))
    }
}
