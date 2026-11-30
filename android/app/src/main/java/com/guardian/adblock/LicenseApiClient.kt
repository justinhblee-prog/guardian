package com.guardian.adblock

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction


/**
 * Validate the pinned verifier key before consuming a server-side device slot.
 * If the key is missing or malformed, activation must fail locally before HTTP.
 */
internal fun validateLicensePublicKeyConfiguration(encoded: String) {
    require(encoded.isNotBlank()) { "라이선스 검증 공개키가 앱에 설정되지 않았습니다. 운영 공개키를 포함해 앱을 다시 빌드하세요." }
    val bytes = try {
        java.util.Base64.getDecoder().decode(encoded)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("라이선스 검증 공개키 인코딩이 올바르지 않습니다.", error)
    }
    val key = try {
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes)) as? RSAPublicKey
    } catch (error: Exception) {
        throw IllegalArgumentException("라이선스 검증 공개키 형식이 올바르지 않습니다.", error)
    } ?: throw IllegalArgumentException("라이선스 검증 공개키는 RSA 키여야 합니다.")
    require(key.modulus.bitLength() >= 2048) { "라이선스 검증 공개키는 RSA 2048비트 이상이어야 합니다." }
}

internal fun isLicensePublicKeyConfigurationValid(encoded: String): Boolean =
    try {
        validateLicensePublicKeyConfiguration(encoded)
        true
    } catch (_: IllegalArgumentException) {
        false
    }

/** The status endpoint returns HTTP 200 with status=free for revoked devices. */
internal fun isActiveLicenseStatus(status: String): Boolean =
    status.equals("active", ignoreCase = true)

/** Parse only an HTTPS origin; API paths are appended from fixed internal constants. */
internal fun parseLicenseApiBaseUrl(value: String): URL {
    val base = value.trim()
    require(base.isNotBlank()) { "라이선스 API 주소가 앱 빌드에 설정되지 않았습니다." }
    val parsed = URL(base)
    require(
        parsed.protocol.equals("https", ignoreCase = true) &&
            parsed.host.isNotBlank() &&
            parsed.userInfo == null &&
            parsed.query == null &&
            parsed.ref == null &&
            (parsed.path.isEmpty() || parsed.path == "/") &&
            (parsed.port == -1 || parsed.port in 1..65535)
    ) {
        "라이선스 API 주소는 경로·인증 정보·쿼리·fragment가 없는 HTTPS origin이어야 합니다."
    }
    return URL(parsed.protocol, parsed.host, parsed.port, "")
}


internal fun decodeLicenseApiResponseUtf8(bytes: ByteArray): String =
    try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        throw IllegalArgumentException("라이선스 API 응답이 올바른 UTF-8이 아닙니다.")
    }

/** Validate the complete client-side license service configuration without network access. */
internal fun isLicenseServiceConfigurationValid(baseUrl: String, encodedPublicKey: String): Boolean =
    try {
        parseLicenseApiBaseUrl(baseUrl)
        validateLicensePublicKeyConfiguration(encodedPublicKey)
        true
    } catch (_: Exception) {
        false
    }

/** Return true when a saved API origin differs from the APK's canonical origin. */
internal fun shouldRetryLicenseApiWithBuildDefault(configured: String, buildDefault: String): Boolean =
    try {
        parseLicenseApiBaseUrl(configured).toExternalForm() !=
            parseLicenseApiBaseUrl(buildDefault).toExternalForm()
    } catch (_: Exception) {
        false
    }

/** HTTP failures retain their status so background work can distinguish retryable outages. */
internal class LicenseApiException(
    val statusCode: Int,
    message: String
) : IOException(message) {
    val isRetryable: Boolean
        get() = statusCode == 408 || statusCode == 429 || statusCode >= 500

    /** A 403 from refresh means the server no longer grants this device an entitlement. */
    val invalidatesEntitlement: Boolean
        get() = statusCode == 403
}

/** Safe, stable failure classification for the license activation preflight. */
internal class LicenseActivationFailure(
    val safeCode: String,
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/** HTTPS-only client for the Guardian license service. Call from a worker thread. */
internal object LicenseApiClient {
    private const val PREFS = "guardian_server_settings"
    private const val KEY_LICENSE_API_BASE_URL = "license_api_base_url"
    private const val MAX_RESPONSE_BYTES = 8192

    fun configuredBaseUrl(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LICENSE_API_BASE_URL, null)
            ?.takeIf { it.isNotBlank() }
            ?: BuildConfig.LICENSE_API_BASE_URL

    /** Includes a user-saved HTTPS origin, not only the build-time default. */
    fun isConfigured(context: Context): Boolean =
        isLicenseServiceConfigurationValid(configuredBaseUrl(context), BuildConfig.LICENSE_PUBLIC_KEY)

    fun saveBaseUrl(context: Context, value: String) {
        val normalized = parseLicenseApiBaseUrl(value).toExternalForm().trimEnd('/')
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LICENSE_API_BASE_URL, normalized).apply()
    }

    fun resetBaseUrl(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_LICENSE_API_BASE_URL).apply()
    }
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    @Synchronized
    fun activate(context: Context, licenseKey: String, appVersion: String): LicenseEntitlementVerifier.Entitlement {
        require(licenseKey.isNotBlank() && licenseKey.length <= 100) { "라이선스 키를 확인하세요." }
        // Verify the live server's actual signing operation against this APK's pinned key
        // before the server allocates a device activation slot.
        validateLicensePublicKeyConfiguration(BuildConfig.LICENSE_PUBLIC_KEY)
        verifyLiveSigner(context)
        val response = post(context,
            "/v1/licenses/activate",
            JSONObject()
                .put("licenseKey", licenseKey.trim().uppercase())
                .put("deviceBinding", LicenseEntitlementStore.deviceBinding(context))
                .put("appVersion", appVersion.take(40))
        )
        return persistToken(context, response)
    }

    @Synchronized
    fun refresh(context: Context): LicenseEntitlementVerifier.Entitlement {
        val current = LicenseEntitlementStore.currentForRefresh(context)
            ?: throw IllegalStateException("갱신할 라이선스 정보가 없습니다.")
        verifyLiveSigner(context)
        val response = try {
            post(context,
                "/v1/licenses/refresh",
                JSONObject()
                    .put("deviceBinding", LicenseEntitlementStore.deviceBinding(context))
                    .put("licenseRef", current.licenseRef)
            )
        } catch (error: LicenseApiException) {
            if (error.invalidatesEntitlement) {
                // A server-side revoke/deactivation/product disable must not leave
                // an offline Pro token active until its local expiry timestamp.
                LicenseEntitlementStore.clear(context)
            }
            throw error
        }
        return persistToken(context, response)
    }

    @Synchronized
    fun deactivate(context: Context): Boolean {
        // Never discard the local renewal credential merely because the app's
        // pinned verifier key is missing or malformed.
        validateLicensePublicKeyConfiguration(BuildConfig.LICENSE_PUBLIC_KEY)
        // Expired signed tokens do not grant Pro access, but their verified licenseRef
        // is still required to release the server-side device activation slot.
        val current = LicenseEntitlementStore.currentForRefresh(context)
            ?: return LicenseEntitlementStore.clear(context)
        post(context,
            "/v1/licenses/deactivate",
            JSONObject()
                .put("deviceBinding", LicenseEntitlementStore.deviceBinding(context))
                .put("licenseRef", current.licenseRef)
        )
        return LicenseEntitlementStore.clear(context)
    }

    @Synchronized
    fun status(context: Context): JSONObject {
        val current = LicenseEntitlementStore.current(context)
            ?: return JSONObject().put("status", "free")
        val response = try {
            post(context,
                "/v1/licenses/status",
                JSONObject()
                    .put("deviceBinding", LicenseEntitlementStore.deviceBinding(context))
                    .put("licenseRef", current.licenseRef)
            )
        } catch (error: LicenseApiException) {
            if (error.invalidatesEntitlement) {
                LicenseEntitlementStore.clear(context)
            }
            throw error
        }
        // The API intentionally returns HTTP 200 + status=free when the
        // device activation was revoked or deactivated; treat that as loss
        // of entitlement, not as a successful Pro status check.
        if (!isActiveLicenseStatus(response.optString("status"))) {
            LicenseEntitlementStore.clear(context)
        }
        return response
    }

    @Synchronized
    fun verifyGooglePlayPurchase(
        context: Context,
        purchaseToken: String,
        productId: String,
        appVersion: String
    ): JSONObject {
        require(purchaseToken.isNotBlank() && purchaseToken.length <= 4096) {
            "Google Play 구매 확인 정보가 올바르지 않습니다."
        }
        require(productId.matches(Regex("[A-Za-z0-9_.-]{1,120}"))) {
            "Google Play 구독 상품 정보가 올바르지 않습니다."
        }
        validateLicensePublicKeyConfiguration(BuildConfig.LICENSE_PUBLIC_KEY)
        val response = post(
            context,
            "/v1/billing/google-play/verify",
            JSONObject()
                .put("purchaseToken", purchaseToken)
                .put("productId", productId)
                .put("deviceBinding", LicenseEntitlementStore.deviceBinding(context))
                .put("appVersion", appVersion.take(40))
        )
        if (response.optBoolean("entitled", false)) {
            persistToken(context, response)
        } else {
            val revokedLicenseRef = response.optString("licenseRef")
            if (revokedLicenseRef.isNotBlank()) {
                LicenseEntitlementStore.clearIfLicenseRef(context, revokedLicenseRef)
            }
        }
        return response
    }

    fun submitSupportTicket(
        context: Context,
        category: String,
        subject: String,
        message: String,
        email: String = ""
    ): JSONObject = post(
        context,
        "/v1/support/tickets",
        JSONObject()
            .put("category", category)
            .put("subject", subject)
            .put("message", message)
            .put("email", email)
    )

    fun lookupSupportTicket(
        context: Context,
        ticketRef: String,
        accessToken: String
    ): JSONObject = post(
        context,
        "/v1/support/tickets/lookup",
        JSONObject()
            .put("ticketRef", ticketRef.trim().uppercase())
            .put("accessToken", accessToken.trim())
    )

    
    private fun verifyLiveSigner(context: Context) {
        val readiness = try {
            get(context, "/ready")
        } catch (error: LicenseApiException) {
            throw LicenseActivationFailure(
                "LICENSE_SERVER_HTTP_${error.statusCode}",
                "라이선스 서버 준비 상태 요청 실패 (HTTP ${error.statusCode})",
                error
            )
        }
        if (!readiness.optBoolean("ok") ||
            readiness.optString("service") != "guardian-license-api") {
            throw LicenseActivationFailure(
                "LICENSE_SERVER_NOT_READY",
                "운영 라이선스 서버가 활성화 요청을 받을 준비가 되지 않았습니다."
            )
        }
        val proof = readiness.optJSONObject("signerProof")
            ?: throw LicenseActivationFailure(
                "LICENSE_SIGNER_PROOF_MISSING",
                "운영 라이선스 서버 /ready 응답에 signerProof가 없습니다. 서버 서명 설정 또는 배포가 필요합니다."
            )
        try {
            LicenseSignerProofVerifier.verify(
                payload = proof.optString("payload"),
                signatureBase64 = proof.optString("signature"),
                publicKeyX509Base64 = BuildConfig.LICENSE_PUBLIC_KEY,
                nowEpochSeconds = System.currentTimeMillis() / 1000L
            )
        } catch (error: IllegalArgumentException) {
            throw LicenseActivationFailure(
                "LICENSE_SIGNER_PROOF_INVALID",
                "운영 서버 서명 증명이 앱에 내장된 검증 공개키와 일치하지 않거나 형식이 올바르지 않습니다.",
                error
            )
        }
    }

    private fun get(context: Context, path: String): JSONObject {
        val configured = configuredBaseUrl(context)
        return try {
            getFromBaseUrl(configured, path)
        } catch (primaryDnsError: UnknownHostException) {
            val buildDefault = BuildConfig.LICENSE_API_BASE_URL
            if (!shouldRetryLicenseApiWithBuildDefault(configured, buildDefault)) {
                throw IOException("라이선스 서버 주소를 DNS에서 찾을 수 없습니다. 네트워크의 DNS 연결을 확인하세요.", primaryDnsError)
            }
            try {
                val response = getFromBaseUrl(buildDefault, path)
                resetBaseUrl(context)
                response
            } catch (fallbackError: UnknownHostException) {
                fallbackError.addSuppressed(primaryDnsError)
                throw IOException("저장된 주소와 기본 라이선스 서버 주소 모두 DNS에서 확인되지 않습니다. 네트워크의 DNS 연결을 확인하세요.", fallbackError)
            }
        }
    }

    private fun getFromBaseUrl(base: String, path: String): JSONObject {
        val endpoint = URL(parseLicenseApiBaseUrl(base), path)
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { readBounded(it) } ?: ByteArray(0)
            val responseText = decodeLicenseApiResponseUtf8(bytes)
            if (code !in 200..299) {
                val message = try {
                    JSONObject(responseText).optString("error", "라이선스 서버 요청에 실패했습니다.")
                } catch (_: Exception) {
                    "라이선스 서버 요청에 실패했습니다. (HTTP $code)"
                }
                throw LicenseApiException(code, message)
            }
            return JSONObject(responseText)
        } finally {
            connection.disconnect()
        }
    }

    private fun persistToken(
        context: Context,
        response: JSONObject
    ): LicenseEntitlementVerifier.Entitlement {
        val payload = response.optString("payload")
        val signature = response.optString("signature")
        require(payload.isNotBlank() && signature.isNotBlank()) {
            "서버 응답에 서명된 라이선스 토큰이 없습니다."
        }
        return LicenseEntitlementStore.save(
            context,
            payload.toByteArray(Charsets.UTF_8),
            signature
        )
    }

    private fun post(context: Context, path: String, body: JSONObject): JSONObject {
        val configured = configuredBaseUrl(context)
        return try {
            postToBaseUrl(configured, path, body)
        } catch (primaryDnsError: UnknownHostException) {
            val buildDefault = BuildConfig.LICENSE_API_BASE_URL
            if (!shouldRetryLicenseApiWithBuildDefault(configured, buildDefault)) {
                throw IOException("라이선스 서버 주소를 DNS에서 찾을 수 없습니다. 네트워크의 DNS 연결을 확인하세요.", primaryDnsError)
            }
            try {
                // A previously saved custom origin may be stale. Retry once against
                // the APK-pinned production origin; clear the override only on success.
                val response = postToBaseUrl(buildDefault, path, body)
                resetBaseUrl(context)
                response
            } catch (fallbackError: UnknownHostException) {
                fallbackError.addSuppressed(primaryDnsError)
                throw IOException("저장된 주소와 기본 라이선스 서버 주소 모두 DNS에서 확인되지 않습니다. 네트워크의 DNS 연결을 확인하세요.", fallbackError)
            }
        }
    }

    private fun postToBaseUrl(base: String, path: String, body: JSONObject): JSONObject {
        val baseUrl = parseLicenseApiBaseUrl(base)
        val endpoint = URL(baseUrl, path)
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            connection.outputStream.use { output ->
                output.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { readBounded(it) } ?: ByteArray(0)
            val responseText = decodeLicenseApiResponseUtf8(bytes)
            if (code !in 200..299) {
                val message = try {
                    JSONObject(responseText).optString("error", "라이선스 서버 요청에 실패했습니다.")
                } catch (_: Exception) {
                    "라이선스 서버 요청에 실패했습니다. (HTTP $code)"
                }
                throw LicenseApiException(code, message)
            }
            return JSONObject(responseText)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_RESPONSE_BYTES) {
                "라이선스 서버 응답 크기가 제한을 초과했습니다."
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
