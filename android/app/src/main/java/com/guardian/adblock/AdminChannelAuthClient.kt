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

/** Native Neon Auth magic-link flow shared by license administration and private update channels. */
internal object AdminChannelAuthClient {
    private const val PREFS = "guardian_admin_channel_auth_v1"
    private const val TOKEN = "encrypted_admin_token"
    private const val KEY_ALIAS = "guardian_admin_channel_aes_v1"
    private const val MAX_TOKEN_LENGTH = 512
    private const val PENDING_EMAIL = "pending_admin_email"
    private const val NEON_AUTH_HOST = "ep-green-meadow-bif55cy1.neonauth.c-5.ap-southeast-1.aws.neon.tech"
    private const val NEON_AUTH_MAGIC_LINK_PATH = "/guardian/auth/magic-link/verify"

    internal fun isAdminMagicLinkUri(uri: android.net.Uri): Boolean =
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(NEON_AUTH_HOST, ignoreCase = true) &&
            uri.path == NEON_AUTH_MAGIC_LINK_PATH &&
            !uri.getQueryParameter("token").isNullOrBlank()

    fun pendingAdminEmail(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(PENDING_EMAIL, null)
            ?.takeIf { android.util.Patterns.EMAIL_ADDRESS.matcher(it).matches() }

    internal fun rememberAdminEmail(context: Context, email: String) {
        require(email.isNotBlank() && android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches())
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(PENDING_EMAIL, email.trim()).commit()) {
            "관리자 인증 이메일을 저장하지 못했습니다."
        }
    }

    internal fun isValidTokenFormat(token: String): Boolean =
        token.length in 32..MAX_TOKEN_LENGTH && token.none { it.isWhitespace() }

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
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(TOKEN)
            .remove(PENDING_EMAIL)
            .commit()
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
                throw IllegalStateException(message)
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

    private fun authOrigin(authBase: String): String {
        val url = URL(authBase)
        return "${url.protocol}://${url.authority}"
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

    fun sendAdminMagicLink(context: Context, email: String) {
        require(email.isNotBlank() && email.length <= 254 && android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            "관리자 이메일 주소를 확인하세요."
        }
        val (apiBase, authBase) = authBaseUrl(context)
        rememberAdminEmail(context, email.trim())
        requestJson(
            URL(authBase + "/sign-in/magic-link"),
            "POST",
            JSONObject().put("email", email.trim()),
            null,
            authOrigin(apiBase)
        )
    }

    fun signInWithAdminMagicLink(context: Context, email: String, magicLinkOrToken: String) {
        require(email.isNotBlank() && android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            "관리자 이메일 주소를 확인하세요."
        }
        val (apiBase, authBase) = authBaseUrl(context)
        val supplied = magicLinkOrToken.trim()
        val token = if (supplied.startsWith("https://", ignoreCase = true)) {
            val link = android.net.Uri.parse(supplied)
            require(link.host == URL(authBase).host && link.path?.endsWith("/magic-link/verify") == true) {
                "Guardian 관리자 인증 메일에서 받은 링크를 입력하세요."
            }
            link.getQueryParameter("token").orEmpty()
        } else {
            supplied
        }
        require(token.length in 24..4096 && token.none(Char::isWhitespace)) {
            "이메일 인증 링크 또는 토큰을 확인하세요."
        }
        val encodedToken = java.net.URLEncoder.encode(token, Charsets.UTF_8.name())
        val verification = verifyMagicLinkAndCaptureSession(
            URL(authBase + "/magic-link/verify?token=" + encodedToken),
            authOrigin(apiBase)
        )
        require(verification.cookie.isNotBlank()) {
            "인증 링크 검증 후 세션 쿠키를 받지 못했습니다. 링크가 만료되었거나 이미 사용되었을 수 있습니다."
        }
        // Better Auth returns the session token in the verification response
        // when callbackURL is omitted. Use that token directly instead of
        // depending on a second /token request that can lose cookie state.
        val (jwt, sessionCookie) = verification.accessToken?.let { it to verification.cookie } ?: run {
            val (jwtResponse, refreshedCookie) = requestJsonWithCookies(
                URL(authBase + "/token"), "GET", null, verification.cookie, authOrigin(apiBase)
            )
            jwtResponse.optString("token") to refreshedCookie
        }
        require(jwt.length in 32..16_384) { "인증 서버에서 유효한 관리자 세션 토큰을 받지 못했습니다." }
        require(sessionCookie.isNotBlank()) { "인증 서버 세션 쿠키를 저장하지 못했습니다." }
        verifyJwtAndStore(context, apiBase, jwt, sessionCookie)
    }

    fun currentAccessToken(context: Context, fallbackToken: String): String {
        val cookie = GuardianAdminSessionStore.readNeonCookie(context) ?: return fallbackToken
        val base = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context)).toExternalForm().trimEnd('/')
        val discovery = requestJson(URL(base + "/v1/admin/auth/config"), "GET", null, null)
        require(discovery.optBoolean("enabled", false)) { "계정 기반 관리자 인증 설정을 확인할 수 없습니다." }
        val authBase = discovery.optString("authBaseUrl").trimEnd('/')
        val (tokenResponse, refreshedCookie) = requestJsonWithCookies(
            URL(authBase + "/token"), "GET", null, cookie, authOrigin(base)
        )
        val refreshed = tokenResponse.optString("token")
        require(refreshed.length in 32..16_384) { "관리자 세션이 만료되었습니다. 다시 로그인하세요." }
        verifyJwtAndStore(context, base, refreshed, refreshedCookie)
        return refreshed
    }

    private fun verifyJwtAndStore(context: Context, apiBase: String, jwt: String, cookie: String) {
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
            val response = runCatching { JSONObject(decodeLicenseApiResponseUtf8(bytes)) }.getOrNull()
            if (status != 200) {
                val detail = response?.optString("error").orEmpty()
                // Preserve HTTP 403 as an authentication/role failure. Mapping it
                // to IllegalStateException caused the UI to report a VPN engine fault.
                throw GuardianAdminApiException(
                    status,
                    detail.ifBlank { "관리자 계정 인증에 실패했습니다. (HTTP $status)" }
                )
            }
            if (response?.optBoolean("authenticated", false) != true ||
                response.optJSONArray("channels")?.let { a -> (0 until a.length()).any { a.optString(it) == "admin" } } != true) {
                throw GuardianAdminAuthResponseException()
            }
            GuardianAdminSessionStore.saveNeonSession(context, jwt, cookie)
            clearLegacy(context)
        } finally {
            connection.disconnect()
        }
    }

    private data class MagicLinkVerification(val accessToken: String?, val cookie: String)

    private fun verifyMagicLinkAndCaptureSession(
        url: URL,
        trustedOrigin: String
    ): MagicLinkVerification {
        require(url.protocol == "https") { "관리자 인증은 HTTPS 연결만 허용합니다." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json, text/html")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
            setRequestProperty("Origin", trustedOrigin)
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 16_384) { "관리자 인증 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            require(status in 200..399) {
                val detail = runCatching { JSONObject(decodeLicenseApiResponseUtf8(bytes)).optString("message") }
                    .getOrDefault("")
                "관리자 인증 링크 검증 실패 (HTTP $status) " + detail
            }
            val location = connection.getHeaderField("Location")
            if (status in 300..399 && !location.isNullOrBlank()) {
                val redirect = URL(url, location)
                require(redirect.protocol == "https" && redirect.host.equals(url.host, true)) {
                    "인증 서버가 허용되지 않은 주소로 이동을 요청했습니다."
                }
            }
            val accessToken = if (status in 200..299) {
                val response = runCatching { JSONObject(decodeLicenseApiResponseUtf8(bytes)) }
                    .getOrElse { throw GuardianAdminAuthResponseException(it) }
                response.optString("token").takeIf { it.length in 32..16_384 }
            } else {
                null
            }
            val cookies = connection.headerFields.entries
                .filter { it.key.equals("Set-Cookie", true) }
                .flatMap { it.value.orEmpty() }
                .mapNotNull { it.substringBefore(';').trim().takeIf(String::isNotBlank) }
            val sessionCookies = linkedMapOf<String, String>()
            cookies.forEach { sessionCookies[it.substringBefore('=')] = it }
            return MagicLinkVerification(accessToken, sessionCookies.values.joinToString("; "))
        } finally {
            connection.disconnect()
        }
    }

    private fun requestJson(
        url: URL,
        method: String,
        body: JSONObject?,
        cookie: String?,
        trustedOrigin: String? = null
    ): JSONObject = requestJsonWithCookies(url, method, body, cookie, trustedOrigin).first

    private fun requestJsonWithCookies(
        url: URL,
        method: String,
        body: JSONObject?,
        cookie: String?,
        trustedOrigin: String? = null
    ): Pair<JSONObject, String> {
        require(url.protocol == "https") { "관리자 인증은 HTTPS 연결만 허용합니다." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
            setRequestProperty("Origin", trustedOrigin ?: "${url.protocol}://${url.authority}")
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
                .filter { it.key.equals("Set-Cookie", true) }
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
