package com.guardian.adblock

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SafeFailureSummaryTest {
    @Test fun missingSignedOptionalFilterManifestHasSpecificSafeMessage() {
        val error = SignedManifestNotPublishedException(
            "android_ads",
            IllegalArgumentException("서버 HTTP 404")
        )
        assertEquals("FILTER_SOURCE_NOT_PUBLISHED", SafeFailureSummary.codeFor(error))
        assertEquals(
            "승인된 서명 필터 원본이 아직 게시되지 않았습니다 · 원본 승인 및 배포 상태 확인 필요",
            SafeFailureSummary.describe(error)
        )
        assertFalse(SafeFailureSummary.describe(error).contains("android_ads"))
    }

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

    @Test fun licenseApiHttpFailuresHaveActionableSafeDescriptions() {
        assertEquals("NETWORK_TIMEOUT", SafeFailureSummary.codeFor(LicenseApiException(408, "private")))
        assertEquals("LICENSE_REJECTED", SafeFailureSummary.codeFor(LicenseApiException(403, "private")))
        assertEquals("LICENSE_CONFLICT", SafeFailureSummary.codeFor(LicenseApiException(409, "private")))
        assertEquals("LICENSE_RATE_LIMITED", SafeFailureSummary.codeFor(LicenseApiException(429, "private")))
        assertEquals("LICENSE_SERVER_ERROR", SafeFailureSummary.codeFor(LicenseApiException(503, "private")))
        assertEquals("LICENSE_REQUEST_FAILED", SafeFailureSummary.codeFor(LicenseApiException(400, "private")))
        assertEquals(
            "라이선스 서버 내부 오류 · 서버 로그 확인 필요",
            SafeFailureSummary.describe(LicenseApiException(503, "private response body"))
        )
        assertFalse(SafeFailureSummary.describe(LicenseApiException(503, "private response body")).contains("private"))
    }

    @Test fun invalidServerTokenSignatureIsDistinguishedFromGenericConfigurationFailures() {
        val error = LicenseTokenSignatureException(IllegalArgumentException("private signature data"))
        assertEquals("LICENSE_SIGNATURE_INVALID", SafeFailureSummary.codeFor(error))
        assertEquals(
            "라이선스 서버 서명 검증 실패 · 앱/서버 공개키 또는 토큰 서명 확인 필요",
            SafeFailureSummary.describe(error)
        )
        assertFalse(SafeFailureSummary.describe(error).contains("private"))
    }

    @Test fun licenseActivationConfigurationResponseAndTokenFailuresAreDistinct() {
        val cases = listOf(
            LicenseApiConfigurationException(IllegalArgumentException("private URL")) to
                ("LICENSE_CONFIGURATION_INVALID" to "라이선스 API 주소 또는 앱 검증 공개키 설정 오류"),
            LicenseApiResponseException(IllegalArgumentException("private response body")) to
                ("LICENSE_RESPONSE_INVALID" to "라이선스 서버 응답 형식 오류 · 서버 응답 계약 확인 필요"),
            LicenseTokenPayloadException(IllegalArgumentException("private token claims")) to
                ("LICENSE_TOKEN_INVALID" to "서명된 라이선스 토큰의 기간·기기·필수 항목 검증 실패")
        )
        cases.forEach { (failure, expected) ->
            assertEquals(expected.first, SafeFailureSummary.codeFor(failure))
            assertEquals(expected.second, SafeFailureSummary.describe(failure))
            assertFalse(SafeFailureSummary.describe(failure).contains("private"))
        }
    }

    @Test fun unknownLegacyOrArbitraryCodeIsGeneric() {
        assertEquals("원인을 안전하게 분류할 수 없는 오류", SafeFailureSummary.describeCode("https://token.invalid/key"))
    }
}
