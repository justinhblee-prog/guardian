package com.guardian.adblock

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.IdentityHashMap
import javax.net.ssl.SSLException

/**
 * Produces user-safe failure descriptions for VPN startup and DNS transport paths.
 * Throwable messages can contain resolver addresses, URLs, local paths, or response text.
 */
internal class GuardianAdminAuthResponseException(cause: Throwable? = null) : IOException("admin_auth_response_invalid", cause)

internal object SafeFailureSummary {
    fun codeFor(error: Throwable): String {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = error
        var fallback = "UNKNOWN_FAILURE"
        var depth = 0
        while (current != null && depth < 8 && seen.add(current)) {
            val code = when (current) {
                is GuardianAdminAuthResponseException -> "ADMIN_AUTH_RESPONSE_INVALID"
                is GuardianAdminApiException -> when (current.statusCode) {
                    403 -> "ADMIN_EMAIL_NOT_VERIFIED_OR_ROLE_MISSING"
                    401 -> "ADMIN_AUTH_FAILED"
                    429 -> "ADMIN_RATE_LIMITED"
                    in 500..599 -> "ADMIN_SERVER_ERROR"
                    else -> "ADMIN_REQUEST_FAILED"
                }
                is LicenseTokenVerificationException -> current.safeCode
                is LicenseActivationFailure -> current.safeCode
                is LicenseApiException -> when (current.statusCode) {
                    400 -> "LICENSE_SERVER_BAD_REQUEST"
                    401, 403 -> "LICENSE_SERVER_AUTH_FAILED"
                    404 -> "LICENSE_SERVER_ENDPOINT_MISSING"
                    429 -> "LICENSE_SERVER_RATE_LIMITED"
                    in 500..599 -> "LICENSE_SERVER_UNAVAILABLE"
                    else -> "LICENSE_SERVER_REQUEST_FAILED"
                }
                is GuardianHttpStatusException -> "HTTP_${current.statusCode}"
                is SocketTimeoutException -> "NETWORK_TIMEOUT"
                is UnknownHostException -> "DNS_RESOLUTION_FAILED"
                is SSLException -> "TLS_FAILURE"
                is ConnectException -> "CONNECTION_FAILED"
                is SecurityException -> "ACCESS_DENIED"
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

    internal fun describeCode(code: String): String = when (code) {
        "NETWORK_TIMEOUT" -> "네트워크 연결 시간 초과"
        "DNS_RESOLUTION_FAILED" -> "DNS 서버 주소 확인 실패"
        "TLS_FAILURE" -> "보안 연결 검증 실패"
        "CONNECTION_FAILED" -> "서버 연결 실패"
        "ACCESS_DENIED" -> "접근 권한 거부"
        "INVALID_CONFIGURATION_OR_RESPONSE" -> "설정 또는 응답 형식 확인 필요"
        "LICENSE_SIGNER_PROOF_MISSING" -> "운영 서버에 라이선스 서명 증명 설정이 없습니다"
        "LICENSE_SIGNER_PROOF_INVALID" -> "운영 서버 서명이 앱의 검증 공개키와 일치하지 않습니다"
        "LICENSE_SERVER_NOT_READY" -> "운영 라이선스 서버가 활성화 준비 상태가 아닙니다"
        "LICENSE_SERVER_UNAVAILABLE" -> "운영 라이선스 서버 내부 오류(HTTP 5xx)"
        "LICENSE_SERVER_ENDPOINT_MISSING" -> "운영 라이선스 API 경로를 찾을 수 없습니다(HTTP 404)"
        "LICENSE_SERVER_AUTH_FAILED" -> "운영 라이선스 API 인증이 거부되었습니다"
        "LICENSE_SERVER_RATE_LIMITED" -> "라이선스 요청 한도를 초과했습니다"
        "LICENSE_SERVER_BAD_REQUEST" -> "라이선스 서버가 활성화 요청 형식을 거부했습니다"
        "LICENSE_SERVER_REQUEST_FAILED" -> "라이선스 서버가 활성화 사전 검증 요청을 거부했습니다"
        "LICENSE_TOKEN_SIGNATURE_INVALID" -> "라이선스 서버 서명 검증 실패"
        "LICENSE_TOKEN_DEVICE_MISMATCH" -> "이 기기에 발급된 라이선스가 아닙니다"
        "LICENSE_TOKEN_TIME_INVALID" -> "기기 시간 또는 라이선스 유효 기간 확인 필요"
        "LICENSE_TOKEN_KEY_INVALID" -> "앱에 포함된 라이선스 검증 키 오류"
        "LICENSE_TOKEN_PAYLOAD_INVALID" -> "라이선스 서버 응답의 필수 정보가 올바르지 않습니다"
        "ADMIN_AUTH_RESPONSE_INVALID" -> "관리자 인증 서버 응답 형식이 올바르지 않습니다"
        "ADMIN_AUTH_FAILED" -> "관리자 인증 정보가 올바르지 않습니다"
        "ADMIN_EMAIL_NOT_VERIFIED_OR_ROLE_MISSING" -> "관리자 이메일 인증이 완료되지 않았거나 관리자 권한이 없습니다. 이메일 인증을 마친 뒤 다시 로그인하세요"
        "ADMIN_RATE_LIMITED" -> "관리자 요청이 많습니다. 잠시 후 다시 시도하세요"
        "ADMIN_SERVER_ERROR" -> "관리자 서버에서 일시적인 오류가 발생했습니다"
        "ADMIN_REQUEST_FAILED" -> "관리자 요청을 처리하지 못했습니다"
        "INVALID_RUNTIME_STATE" -> "보호 엔진 내부 상태 오류"
        "IO_FAILURE" -> "네트워크 또는 입출력 오류"
        "HTTP_400" -> "업데이트 서버 요청 형식 오류(HTTP 400)"
        "HTTP_401", "HTTP_403" -> "GitHub 접근 인증 또는 권한 제한(HTTP ${code.removePrefix("HTTP_")})"
        "HTTP_404" -> "업데이트 목록 또는 파일을 찾을 수 없음(HTTP 404)"
        "HTTP_408" -> "업데이트 서버 응답 시간 초과(HTTP 408)"
        "HTTP_409" -> "업데이트 요청 충돌(HTTP 409)"
        "HTTP_413" -> "업데이트 응답 크기 제한 초과(HTTP 413)"
        "HTTP_422" -> "업데이트 서버가 요청을 처리할 수 없음(HTTP 422)"
        "HTTP_429" -> "GitHub 요청 한도 초과(HTTP 429)"
        else -> if (code.matches(Regex("HTTP_5[0-9]{2}"))) {
            "GitHub 서버 일시 오류(${code.removePrefix("HTTP_")})"
        } else {
            "원인을 안전하게 분류할 수 없는 오류"
        }
    }
}
