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

    @Test fun diagnosticTypeChainReportsClassesWithoutLeakingMessages() {
        val error = IllegalStateException(
            "secret URL https://private.invalid",
            IOException("private path", SocketTimeoutException("private resolver"))
        )
        val chain = SafeFailureSummary.diagnosticTypeChain(error)
        assertEquals("IllegalStateException -> IOException -> SocketTimeoutException", chain)
        assertFalse(chain.contains("private"))
        assertFalse(chain.contains("https://"))
    }

    @Test fun diagnosticTypeChainStopsAtEightCauses() {
        var error: Throwable = IOException("private")
        repeat(12) { error = IllegalStateException("private", error) }
        assertEquals(8, SafeFailureSummary.diagnosticTypeChain(error).split(" -> ").size)
    }

    @Test fun updaterHttpStatusesAreSpecificAndDoNotExposeResponseBodies() {
        assertEquals("HTTP_403", SafeFailureSummary.codeFor(GuardianHttpStatusException(403)))
        assertEquals("HTTP_408", SafeFailureSummary.codeFor(GuardianHttpStatusException(408)))
        assertEquals("HTTP_429", SafeFailureSummary.codeFor(GuardianHttpStatusException(429)))
        assertEquals("GitHub 접근 인증 또는 권한 제한(HTTP 403)", SafeFailureSummary.describe(GuardianHttpStatusException(403)))
        assertEquals("업데이트 서버 응답 시간 초과(HTTP 408)", SafeFailureSummary.describe(GuardianHttpStatusException(408)))
        assertEquals("GitHub 요청 한도 초과(HTTP 429)", SafeFailureSummary.describe(GuardianHttpStatusException(429)))
        assertEquals("GitHub 서버 일시 오류(501)", SafeFailureSummary.describe(GuardianHttpStatusException(501)))
        assertEquals("원인을 안전하게 분류할 수 없는 오류", SafeFailureSummary.describe(GuardianHttpStatusException(418)))
    }

    @Test fun classifiesMalformedAdminAuthResponsesWithoutCallingThemEngineFailures() {
        val error = GuardianAdminAuthResponseException(IOException("private response body"))
        assertEquals("ADMIN_AUTH_RESPONSE_INVALID", SafeFailureSummary.codeFor(error))
        assertEquals("관리자 인증 서버 응답 형식이 올바르지 않습니다", SafeFailureSummary.describe(error))
        assertFalse(SafeFailureSummary.describe(error).contains("private"))
    }

    @Test fun unknownLegacyOrArbitraryCodeIsGeneric() {
        assertEquals("원인을 안전하게 분류할 수 없는 오류", SafeFailureSummary.describeCode("https://token.invalid/key"))
    }
    @Test fun classifiesLicenseTokenFailuresWithoutExposingInternalMessages() {
        val cases = mapOf(
            "LICENSE_TOKEN_SIGNATURE_INVALID" to "라이선스 서버 서명 검증 실패",
            "LICENSE_TOKEN_DEVICE_MISMATCH" to "이 기기에 발급된 라이선스가 아닙니다",
            "LICENSE_TOKEN_TIME_INVALID" to "기기 시간 또는 라이선스 유효 기간 확인 필요",
            "LICENSE_TOKEN_KEY_INVALID" to "앱에 포함된 라이선스 검증 키 오류",
            "LICENSE_TOKEN_PAYLOAD_INVALID" to "라이선스 서버 응답의 필수 정보가 올바르지 않습니다"
        )
        cases.forEach { (code, description) ->
            val error = LicenseTokenVerificationException(code, IllegalArgumentException("private token and key"))
            assertEquals(code, SafeFailureSummary.codeFor(error))
            assertEquals(description, SafeFailureSummary.describe(error))
            assertFalse(SafeFailureSummary.describe(error).contains("private"))
        }
    }

    @Test fun classifiesAdministratorAuthenticationFailuresWithoutLeakingServerBodies() {
        assertEquals("ADMIN_AUTH_FAILED", SafeFailureSummary.codeFor(GuardianAdminApiException(401, "secret token rejected")))
        val unverified = GuardianAdminApiException(403, "관리자 계정 권한이 없거나 이메일 인증이 완료되지 않았습니다.")
        assertEquals("ADMIN_EMAIL_NOT_VERIFIED_OR_ROLE_MISSING", SafeFailureSummary.codeFor(unverified))
        assertEquals(
            "관리자 이메일 인증이 완료되지 않았거나 관리자 권한이 없습니다. 이메일 인증을 마친 뒤 다시 로그인하세요",
            SafeFailureSummary.describe(unverified)
        )
        assertEquals("ADMIN_RATE_LIMITED", SafeFailureSummary.codeFor(GuardianAdminApiException(429, "private details")))
        assertEquals("ADMIN_SERVER_ERROR", SafeFailureSummary.codeFor(GuardianAdminApiException(503, "private details")))
        assertFalse(SafeFailureSummary.describe(GuardianAdminApiException(401, "secret token rejected")).contains("secret"))
    }

@Test fun licenseActivationFailuresExposeSpecificSafeCauses() {
    assertEquals(
        "운영 서버에 라이선스 서명 증명 설정이 없습니다",
        SafeFailureSummary.describe(LicenseActivationFailure(
            "LICENSE_SIGNER_PROOF_MISSING", "private details"
        ))
    )
    assertEquals(
        "운영 서버 서명이 앱의 검증 공개키와 일치하지 않습니다",
        SafeFailureSummary.describe(LicenseActivationFailure(
            "LICENSE_SIGNER_PROOF_INVALID", "private details"
        ))
    )
    assertEquals(
        "운영 라이선스 서버 내부 오류(HTTP 5xx)",
        SafeFailureSummary.describe(LicenseApiException(503, "private details"))
    )
}

}
