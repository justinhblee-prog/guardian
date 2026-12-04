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

    @Test fun unknownLegacyOrArbitraryCodeIsGeneric() {
        assertEquals("원인을 안전하게 분류할 수 없는 오류", SafeFailureSummary.describeCode("https://token.invalid/key"))
    }
}
