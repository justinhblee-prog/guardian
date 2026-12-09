package com.guardian.adblock
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Native Neon Auth sign-in OTP flow shared by license administration and private update channels. */
internal class GuardianAdminApiException(val statusCode: Int, message: String) : java.io.IOException(message)
internal class GuardianAdminAuthResponseException(cause: Throwable? = null) : java.io.IOException("admin_auth_response_invalid", cause)

internal object AdminChannelAuthClient {
    internal const val ADMIN_SIGN_IN_OTP_SEND_PATH = "/email-otp/send-verification-otp"
    internal const val ADMIN_SIGN_IN_OTP_VERIFY_PATH = "/sign-in/email-otp"
    internal const val ADMIN_SIGN_IN_OTP_TYPE = "sign-in"
    private const val PREFS = "guardian_admin_channel_auth_v1"
    private const val TOKEN = "encrypted_admin_token"
    private const val KEY_ALIAS = "guardian_admin_channel_aes_v1"
    private const val MAX_TOKEN_LENGTH = 512

    internal fun isValidTokenFormat(token: String): Boolean =
        token.length in 32..MAX_TOKEN_LENGTH && token.none { it.isWhitespace() }

    internal fun isValidStoredSessionToken(token: String): Boolean =
        token.length in 32..16_384 && token.none { it.isWhitespace() }

    /**
     * A locally encrypted token is only a credential candidate, not proof of an
     * active administrator session. Refresh Neon Auth when possible, then ask the
     * license API to verify the token and its administrator channel on every UI
     * reconstruction. A rejected token is preserved so diagnosis/logout remains
     * explicit; no license state is changed here.
     */
    fun verifyStoredSession(context: Context): Boolean {
        val storedToken = loadToken(context) ?: return false
        if (!isValidStoredSessionToken(storedToken)) return false
        val token = currentAccessToken(context, storedToken)
        if (!isValidStoredSessionToken(token)) return false
        val base = LicenseApiClient.configuredBaseUrl(context)
        require(base.isNotBlank()) { "운영 라이선스 서버 주소가 설정되지 않았습니다." }
        val endpoint = URL(parseLicenseApiBaseUrl(base).toExternalForm().trimEnd('/') + "/v1/admin/auth/verify")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 4096) { "관리자 인증 서버 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status == 401 || status == 403) return false
            if (status != 200) {
                val message = runCatching {
                    JSONObject(decodeLicenseApiResponseUtf8(bytes)).optString("error")
                }.getOrDefault("").ifBlank { "관리자 인증 서버 오류입니다. (HTTP $status)" }
                throw GuardianAdminApiException(status, message)
            }
            val response = JSONObject(decodeLicenseApiResponseUtf8(bytes))
            return response.optBoolean("authenticated", false) &&
                response.optJSONArray("channels")?.let { channels ->
                    (0 until channels.length()).any { channels.optString(it) == "admin" }
                } == true
        } finally {
            connection.disconnect()
        }
    }

    /** Headers for a native client. Deliberately omit Origin/Referer: Managed Auth
     * validates any supplied browser origin against its trusted-origin allowlist.
     */
    internal fun nativeAuthHeaders(): Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Cache-Control" to "no-store",
        "User-Agent" to "Guardian-AdBlock-Android"
    )

    private fun <T> authStage(stage: GuardianAdminAuthStage, action: () -> T): T {
        return try {
            action()
        } catch (error: GuardianAdminAuthException) {
            throw error
        } catch (error: GuardianAdminSessionStorageException) {
            throw error
        } catch (error: Exception) {
            throw GuardianAdminAuthException(stage, error)
        }
    }

    fun hasStoredToken(context: Context): Boolean = loadToken(context) != null

    fun loadToken(context: Context): String? {
        GuardianAdminSessionStore.read(context)?.let { return it }
        val legacy = runCatching {
            val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TOKEN, null)
                ?: return null
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
            String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
                .takeIf(::isValidTokenFormat)
        }.getOrNull()
        if (legacy != null) {
            runCatching { GuardianAdminSessionStore.save(context, legacy) }
            clearLegacy(context)
        }
        return legacy
    }

    fun clear(context: Context) {
        GuardianAdminSessionStore.clearAll(context)
        clearLegacy(context)
    }

    internal fun clearLegacy(context: Context) {
        val removed = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(TOKEN).commit()
        } catch (error: Exception) {
            throw GuardianAdminSessionStorageException("legacy_preferences_cleanup", error)
        }
        if (!removed) {
            throw GuardianAdminSessionStorageException("legacy_preferences_cleanup")
        }
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        }
    }

    fun verifyAndStore(context: Context, token: String) {
        require(isValidTokenFormat(token)) { "관리자 토큰 형식이 올바르지 않습니다." }
        val base = LicenseApiClient.configuredBaseUrl(context)
        require(base.isNotBlank()) { "운영 라이선스 서버 주소가 설정되지 않았습니다. 서버 주소를 먼저 저장하세요." }
        val endpoint = URL(parseLicenseApiBaseUrl(base).toExternalForm().trimEnd('/') + "/v1/admin/auth/verify")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
        }
        try {
            val status = connection.responseCode
            val responseStream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = responseStream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 4096) { "관리자 인증 서버 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status != 200) {
                val serverMessage = runCatching {
                    JSONObject(decodeLicenseApiResponseUtf8(bytes)).optString("error")
                }.getOrDefault("").takeIf { it.isNotBlank() }
                val message = when (status) {
                    401, 403 -> "입력한 관리자 토큰이 현재 서버의 관리자 토큰과 일치하지 않습니다. (HTTP $status)"
                    429 -> "관리자 인증 요청이 제한되었습니다. 잠시 후 다시 시도하세요. (HTTP 429)"
                    in 500..599 -> serverMessage ?: "관리자 인증 서버 오류입니다. (HTTP $status)"
                    else -> serverMessage ?: "관리자 인증 실패: HTTP $status"
                }
                throw GuardianAdminApiException(status, message)
            }
            val response = JSONObject(decodeLicenseApiResponseUtf8(bytes))
            require(response.optBoolean("authenticated", false) &&
                response.optJSONArray("channels")?.let { array ->
                    (0 until array.length()).any { array.optString(it) == "admin" }
                } == true) { "서버가 관리자 업데이트 채널 권한을 확인하지 못했습니다." }
            GuardianAdminSessionStore.save(context, token)
            clearLegacy(context)
        } finally {
            connection.disconnect()
        }
    }

    private fun authBaseUrl(context: Context): Pair<String, String> {
        val apiBase = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context)).toExternalForm().trimEnd('/')
        val discovery = requestJson(URL(apiBase + "/v1/admin/auth/config"), "GET", null, null)
        require(discovery.optBoolean("enabled", false)) {
            "서버에 계정 기반 관리자 인증이 아직 배포되지 않았습니다."
        }
        val authBase = discovery.optString("authBaseUrl").trimEnd('/')
        require(authBase.startsWith("https://")) { "관리자 인증 서버 주소가 올바르지 않습니다." }
        return apiBase to authBase
    }

    fun sendAdminSignInOtp(context: Context, email: String) {
        require(email.isNotBlank() && email.length <= 254 && android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            "관리자 이메일 주소를 확인하세요."
        }
        val (_, authBase) = authStage(GuardianAdminAuthStage.CONFIG_DISCOVERY) { authBaseUrl(context) }
        authStage(GuardianAdminAuthStage.OTP_SEND) {
            requestJson(
                URL(authBase + ADMIN_SIGN_IN_OTP_SEND_PATH),
                "POST",
                JSONObject().put("email", email.trim()).put("type", ADMIN_SIGN_IN_OTP_TYPE),
                null
            )
        }
    }

    fun verifyAdminSignInOtp(context: Context, email: String, otp: String) {
        require(email.isNotBlank() && email.length <= 254 && android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            "관리자 이메일 주소를 확인하세요."
        }
        val code = otp.trim()
        require(code.matches(Regex("[0-9]{4,8}"))) {
            "이메일로 받은 4~8자리 인증 코드를 입력하세요."
        }
        val (apiBase, authBase) = authStage(GuardianAdminAuthStage.CONFIG_DISCOVERY) { authBaseUrl(context) }
        val (_, sessionCookie) = authStage(GuardianAdminAuthStage.OTP_VERIFICATION) {
            requestJsonWithCookies(
                URL(authBase + ADMIN_SIGN_IN_OTP_VERIFY_PATH),
                "POST",
                JSONObject().put("email", email.trim()).put("otp", code),
                null
            )
        }
        authStage(GuardianAdminAuthStage.SESSION_COOKIE) {
            require(sessionCookie.isNotBlank()) {
                "관리자 로그인 OTP는 승인됐지만 로그인 세션 쿠키를 받지 못했습니다. 새 로그인 코드를 요청하세요."
            }
        }
        val (jwtResponse, refreshedCookie) = authStage(GuardianAdminAuthStage.TOKEN_EXCHANGE) {
            requestJsonWithCookies(URL(authBase + "/token"), "GET", null, sessionCookie)
        }
        val jwt = authStage(GuardianAdminAuthStage.ACCESS_TOKEN_VALIDATION) {
            jwtResponse.optString("token").also {
                require(it.length in 32..16_384) {
                    "인증 서버에서 유효한 관리자 세션 토큰을 받지 못했습니다."
                }
            }
        }
        verifyJwtAndStore(context, apiBase, jwt, refreshedCookie)
    }

    fun currentAccessToken(context: Context, fallbackToken: String): String {
        val cookie = GuardianAdminSessionStore.readNeonCookie(context) ?: return fallbackToken
        val base = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context)).toExternalForm().trimEnd('/')
        val discovery = requestJson(URL(base + "/v1/admin/auth/config"), "GET", null, null)
        require(discovery.optBoolean("enabled", false)) { "계정 기반 관리자 인증 설정을 확인할 수 없습니다." }
        val authBase = discovery.optString("authBaseUrl").trimEnd('/')
        val (tokenResponse, refreshedCookie) = requestJsonWithCookies(
            URL(authBase + "/token"), "GET", null, cookie
        )
        val refreshed = tokenResponse.optString("token")
        require(refreshed.length in 32..16_384) { "관리자 세션이 만료되었습니다. 다시 로그인하세요." }
        verifyJwtAndStore(context, base, refreshed, refreshedCookie)
        return refreshed
    }

    private fun verifyJwtAndStore(context: Context, apiBase: String, jwt: String, cookie: String) {
        val response = authStage(GuardianAdminAuthStage.SERVER_VERIFICATION) {
            val connection = (URL(apiBase + "/v1/admin/auth/verify").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $jwt")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-store")
            }
            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                val parsed = try {
                    JSONObject(decodeLicenseApiResponseUtf8(bytes))
                } catch (error: Exception) {
                    throw GuardianAdminAuthResponseException(error)
                }
                if (status != 200) {
                    throw GuardianAdminApiException(
                        status,
                        parsed.optString("error").ifBlank { "관리자 계정 인증에 실패했습니다. (HTTP $status)" }
                    )
                }
                parsed
            } finally {
                connection.disconnect()
            }
        }
        authStage(GuardianAdminAuthStage.ADMIN_ROLE_CHECK) {
            require(response.optBoolean("authenticated", false) &&
                response.optJSONArray("channels")?.let { a ->
                    (0 until a.length()).any { a.optString(it) == "admin" }
                } == true) {
                "서버가 관리자 권한을 확인하지 못했습니다."
            }
        }
        // Keep storage exceptions typed so their failure is not hidden by the
        // broader authentication-stage wrapper.
        GuardianAdminSessionStore.saveNeonSession(context, jwt, cookie)
        clearLegacy(context)
    }

    private fun requestJson(
        url: URL,
        method: String,
        body: JSONObject?,
        cookie: String?
    ): JSONObject = requestJsonWithCookies(url, method, body, cookie).first

    private fun requestJsonWithCookies(
        url: URL,
        method: String,
        body: JSONObject?,
        cookie: String?
    ): Pair<JSONObject, String> {
        require(url.protocol == "https") { "관리자 인증은 HTTPS 연결만 허용합니다." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            nativeAuthHeaders().forEach { (name, value) -> setRequestProperty(name, value) }
            if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 16_384) { "관리자 인증 서버 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            val response = runCatching { JSONObject(decodeLicenseApiResponseUtf8(bytes)) }
                .getOrElse { throw GuardianAdminAuthResponseException(it) }
            if (status !in 200..299) {
                val message = response.optString("message").ifBlank {
                    response.optString("error").ifBlank { "관리자 계정 인증 실패 (HTTP $status)" }
                }
                // Preserve the HTTP status so the UI reports an admin-auth/network
                // failure instead of misclassifying every server rejection as a
                // Guardian VPN engine runtime-state error.
                throw GuardianAdminApiException(status, message)
            }
            val cookies = connection.headerFields.entries
                .filter { it.key?.equals("Set-Cookie", true) == true }
                .flatMap { it.value.orEmpty() }
                .mapNotNull { it.substringBefore(';').trim().takeIf(String::isNotBlank) }
            val cookieValues = linkedMapOf<String, String>()
            cookie.orEmpty().split(';').map(String::trim).filter(String::isNotBlank).forEach {
                cookieValues[it.substringBefore('=')] = it
            }
            cookies.forEach { cookieValues[it.substringBefore('=')] = it }
            return response to cookieValues.values.joinToString("; ")
        } finally {
            connection.disconnect()
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}
