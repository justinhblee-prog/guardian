package com.guardian.adblock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Admin-only license API client.
 * Access tokens are refreshed from the encrypted Neon Auth session immediately
 * before each request; no administrator secret is embedded or separately stored.
 */
internal class GuardianAdminApiException(val statusCode: Int, message: String) : IOException(message)

internal object GuardianAdminApiClient {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    fun authenticate(context: Context): JSONArray = listLicenses(context)

    fun listLicenses(context: Context): JSONArray =
        request(context, "GET", "/v1/admin/licenses", null)
            .optJSONArray("licenses") ?: JSONArray()

    fun issueLicense(
        context: Context,
        customerName: String,
        customerEmail: String,
        orderRef: String,
        validDays: Int,
        maxDevices: Int,
        planCode: String
    ): JSONObject {
        require(validDays in 1..36_500) { "라이선스 유효 기간은 1~36500일이어야 합니다." }
        require(maxDevices in 1..20) { "기기 수 제한은 1~20대여야 합니다." }
        require(planCode in setOf("short_7d", "monthly_30d", "quarterly_90d", "annual_365d", "custom")) {
            "지원하지 않는 라이선스 유형입니다."
        }
        val body = JSONObject()
            .put("validDays", validDays)
            .put("maxDevices", maxDevices)
            .put("planCode", planCode)
        if (customerName.isNotBlank() || customerEmail.isNotBlank() || orderRef.isNotBlank()) {
            body.put("customer", JSONObject()
                .put("name", customerName.trim())
                .put("email", customerEmail.trim())
                .put("orderRef", orderRef.trim()))
        }
        return request(context, "POST", "/v1/admin/licenses", body)
    }

    fun revokeLicense(context: Context, licenseId: String) {
        require(licenseId.matches(Regex("[0-9a-fA-F-]{36}"))) { "라이선스 식별자가 올바르지 않습니다." }
        request(context, "POST", "/v1/admin/licenses/$licenseId/revoke", JSONObject())
    }

    private fun request(
        context: Context,
        method: String,
        path: String,
        body: JSONObject?
    ): JSONObject {
        val token = AdminChannelAuthClient.currentAccessToken(context, "")
        require(token.length in 32..16_384 && token.none(Char::isWhitespace)) {
            "관리자 로그인 세션이 없습니다. 설정 > 일반에서 관리자 이메일 인증을 완료하세요."
        }
        val base = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context))
        val connection = (URL(base, path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Cache-Control", "no-store")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_RESPONSE_BYTES) {
                        throw IOException("관리자 서버 응답 크기가 제한을 초과했습니다.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            val response = try {
                JSONObject(decodeLicenseApiResponseUtf8(bytes))
            } catch (error: Exception) {
                throw IOException("관리자 서버 응답 형식이 올바르지 않습니다.", error)
            }
            if (status !in 200..299) {
                val message = response.optString("error").ifBlank { "관리자 요청 실패 (HTTP $status)" }
                throw GuardianAdminApiException(status, message)
            }
            return response
        } finally {
            connection.disconnect()
        }
    }
}
