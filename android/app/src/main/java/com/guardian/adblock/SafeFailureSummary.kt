package com.guardian.adblock

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.IdentityHashMap
import javax.net.ssl.SSLException

/**
 * A safe, stage-specific failure raised while persisting an administrator session.
 * The stage is a fixed internal identifier; the underlying exception is never shown.
 */
internal class GuardianAdminSessionStorageException(
    val stage: String,
    cause: Throwable? = null
) : IOException("admin_session_storage_failed:$stage", cause)

internal enum class GuardianAdminAuthStage(val id: String, val failureCode: String) {
    CONFIG_DISCOVERY("config_discovery", "ADMIN_AUTH_CONFIG_FAILED"),
    OTP_SEND("otp_send", "ADMIN_OTP_SEND_FAILED"),
    OTP_VERIFICATION("otp_verification", "ADMIN_OTP_VERIFY_FAILED"),
    SESSION_COOKIE("session_cookie", "ADMIN_SESSION_COOKIE_FAILED"),
    TOKEN_EXCHANGE("token_exchange", "ADMIN_TOKEN_EXCHANGE_FAILED"),
    ACCESS_TOKEN_VALIDATION("access_token_validation", "ADMIN_ACCESS_TOKEN_INVALID"),
    SERVER_VERIFICATION("server_verification", "ADMIN_SERVER_VERIFY_FAILED"),
    ADMIN_ROLE_CHECK("admin_role_check", "ADMIN_ROLE_DENIED")
}

internal class GuardianAdminAuthException(
    val stage: GuardianAdminAuthStage,
    cause: Throwable
) : IOException("guardian_admin_auth_failed:${stage.id}", cause)

/** Fixed, user-safe categories for license activation failures; raw causes are never shown. */
internal class LicenseApiConfigurationException(cause: Throwable? = null) :
    IllegalArgumentException("license_api_configuration_invalid", cause)

internal class LicenseApiResponseException(cause: Throwable? = null) :
    IllegalArgumentException("license_api_response_invalid", cause)

internal class LicenseTokenPayloadException(cause: Throwable? = null) :
    IllegalArgumentException("license_token_payload_invalid", cause)

/** Stable, user-safe category for a server token whose RSA signature cannot be verified. */
internal class LicenseTokenSignatureException(cause: Throwable? = null) :
    IllegalArgumentException("license_token_signature_invalid", cause)

/**
 * Produces user-safe failure descriptions for VPN startup and DNS transport paths.
 * Throwable messages can contain resolver addresses, URLs, local paths, or response text.
 */
internal class AdminChannelAuthenticationRequiredException : IllegalStateException()

internal object SafeFailureSummary {
    fun codeFor(error: Throwable): String {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var fallback = "UNKNOWN_FAILURE"
        var depth = 0
        while (current != null && depth < 8 && seen.add(current)) {
            val code = when (current) {
                is SocketTimeoutException -> "NETWORK_TIMEOUT"
                is UnknownHostException -> "DNS_RESOLUTION_FAILED"
                is SSLException -> "TLS_FAILURE"
                is ConnectException -> "CONNECTION_FAILED"
                is SecurityException -> "ACCESS_DENIED"
                is AdminChannelAuthenticationRequiredException -> "ADMIN_AUTH_REQUIRED"
                is GuardianAdminAuthResponseException -> "ADMIN_AUTH_RESPONSE_INVALID"
                is GuardianAdminSessionStorageException -> "ADMIN_SESSION_STORAGE_FAILED"
                is GuardianAdminAuthException -> current.stage.failureCode
                is GuardianAdminApiException -> when (current.statusCode) {
                    401, 403 -> "ADMIN_AUTH_FAILED"
                    429 -> "ADMIN_RATE_LIMITED"
                    in 500..599 -> "ADMIN_SERVER_ERROR"
                    else -> "ADMIN_REQUEST_FAILED"
                }
                is LicenseApiConfigurationException -> "LICENSE_CONFIGURATION_INVALID"
                is LicenseApiResponseException -> "LICENSE_RESPONSE_INVALID"
                is LicenseTokenPayloadException -> "LICENSE_TOKEN_INVALID"
                is LicenseTokenSignatureException -> "LICENSE_SIGNATURE_INVALID"
                is SignedManifestNotPublishedException -> "FILTER_SOURCE_NOT_PUBLISHED"
                is LicenseApiException -> when (current.statusCode) {
                    408 -> "NETWORK_TIMEOUT"
                    401, 403 -> "LICENSE_REJECTED"
                    409 -> "LICENSE_CONFLICT"
                    429 -> "LICENSE_RATE_LIMITED"
                    in 500..599 -> "LICENSE_SERVER_ERROR"
                    else -> "LICENSE_REQUEST_FAILED"
                }
                is IllegalArgumentException -> "INVALID_CONFIGURATION_OR_RESPONSE"
                is IllegalStateException -> "INVALID_RUNTIME_STATE"
                is IOException -> "IO_FAILURE"
                else -> null
            }
            if (code != null) {
                fallback = code
                if (code != "INVALID_RUNTIME_STATE") return code
            }
            current = current.cause
            depth++
        }
        return fallback
    }

    /** Returns an HTTP status only; response bodies and credentials are never exposed. */
    fun adminAuthHttpStatus(error: Throwable): Int? {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8 && seen.add(current)) {
            if (current is GuardianAdminApiException) return current.statusCode
            current = current.cause
            depth++
        }
        return null
    }

    /** Returns only a fixed internal stage identifier; never emits server or credential data. */
    fun adminAuthStage(error: Throwable): String? {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8 && seen.add(current)) {
            when (current) {
                is GuardianAdminAuthException -> return current.stage.id
                is GuardianAdminSessionStorageException -> return "session_storage:${current.stage}"
            }
            current = current.cause
            depth++
        }
        return null
    }

    /** Exception type chain for CI diagnostics; never emits messages, URLs, paths, or resolver data. */
    fun diagnosticTypeChain(error: Throwable): String {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val types = mutableListOf<String>()
        var current: Throwable? = error
        while (current != null && types.size < 8 && seen.add(current)) {
            types += current.javaClass.simpleName.ifBlank { "Throwable" }
            current = current.cause
        }
        return types.joinToString(" -> ")
    }

    fun describe(error: Throwable): String = describeCode(codeFor(error))
    /**
     * Uses a caller-specific fallback for generic IllegalStateException values.
     * Generic application state errors must not be mislabeled as VPN engine failures
     * when surfaced by admin, updater, license, or support operations.
     */
    fun describeForOperation(error: Throwable, unexpectedStateMessage: String): String {
        val code = codeFor(error)
        return if (code == "INVALID_RUNTIME_STATE") unexpectedStateMessage else describeCode(code)
    }


    internal fun describeCode(code: String): String = when (code) {
        "NETWORK_TIMEOUT" -> "네트워크 연결 시간 초과"
        "DNS_RESOLUTION_FAILED" -> "DNS 서버 주소 확인 실패"
        "TLS_FAILURE" -> "보안 연결 검증 실패"
        "CONNECTION_FAILED" -> "서버 연결 실패"
        "ACCESS_DENIED" -> "접근 권한 거부"
        "ADMIN_AUTH_REQUIRED" -> "개발 업데이트 관리자 인증 필요"
        "ADMIN_AUTH_RESPONSE_INVALID" -> "관리자 인증 서버 응답 형식이 올바르지 않습니다"
        "ADMIN_SESSION_STORAGE_FAILED" -> "관리자 로그인은 확인됐지만 기기 내 세션 저장에 실패했습니다"
        "ADMIN_AUTH_CONFIG_FAILED" -> "관리자 인증 서버 설정 조회에 실패했습니다"
        "ADMIN_OTP_SEND_FAILED" -> "관리자 로그인 코드 발송에 실패했습니다"
        "ADMIN_OTP_VERIFY_FAILED" -> "이메일 관리자 인증 코드 확인에 실패했습니다"
        "ADMIN_SESSION_COOKIE_FAILED" -> "관리자 로그인 세션을 받지 못했습니다"
        "ADMIN_TOKEN_EXCHANGE_FAILED" -> "관리자 로그인 세션 토큰 발급에 실패했습니다"
        "ADMIN_ACCESS_TOKEN_INVALID" -> "관리자 로그인 세션 토큰이 올바르지 않습니다"
        "ADMIN_SERVER_VERIFY_FAILED" -> "Guardian 서버의 관리자 인증 확인에 실패했습니다"
        "ADMIN_ROLE_DENIED" -> "해당 계정에 Guardian 관리자 권한이 없습니다"
        "ADMIN_AUTH_FAILED" -> "관리자 인증 정보가 올바르지 않습니다"
        "ADMIN_RATE_LIMITED" -> "관리자 요청이 많습니다. 잠시 후 다시 시도하세요"
        "ADMIN_SERVER_ERROR" -> "관리자 서버에서 일시적인 오류가 발생했습니다"
        "ADMIN_REQUEST_FAILED" -> "관리자 요청을 처리하지 못했습니다"
        "LICENSE_CONFIGURATION_INVALID" -> "라이선스 API 주소 또는 앱 검증 공개키 설정 오류"
        "LICENSE_RESPONSE_INVALID" -> "라이선스 서버 응답 형식 오류 · 서버 응답 계약 확인 필요"
        "LICENSE_TOKEN_INVALID" -> "서명된 라이선스 토큰의 기간·기기·필수 항목 검증 실패"
        "LICENSE_SIGNATURE_INVALID" -> "라이선스 서버 서명 검증 실패 · 앱/서버 공개키 또는 토큰 서명 확인 필요"
        "FILTER_SOURCE_NOT_PUBLISHED" -> "승인된 서명 필터 원본이 아직 게시되지 않았습니다 · 원본 승인 및 배포 상태 확인 필요"
        "LICENSE_REJECTED" -> "라이선스가 서버에서 거부되었습니다. 키·만료·정지 상태를 확인하세요"
        "LICENSE_CONFLICT" -> "라이선스 기기 등록 한도 또는 상태 충돌"
        "LICENSE_RATE_LIMITED" -> "라이선스 요청 횟수 제한 · 잠시 후 다시 시도하세요"
        "LICENSE_SERVER_ERROR" -> "라이선스 서버 내부 오류 · 서버 로그 확인 필요"
        "LICENSE_REQUEST_FAILED" -> "라이선스 서버 요청 실패"
        "INVALID_CONFIGURATION_OR_RESPONSE" -> "설정 또는 응답 형식 확인 필요"
        "INVALID_RUNTIME_STATE" -> "보호 엔진 내부 상태 오류"
        "IO_FAILURE" -> "네트워크 또는 입출력 오류"
        else -> "원인을 안전하게 분류할 수 없는 오류"
    }
}
