package com.guardian.adblock

import android.content.Context
import java.net.URI

/** Runtime-selectable HTTPS origin for signed filter manifests; signing trust stays in the APK. */
internal object FilterDistributionSettings {
    private const val PREFS = "guardian_server_settings"
    private const val KEY_FILTER_MANIFEST_BASE_URL = "filter_manifest_base_url"
    private const val KEY_GUARDIAN_FILTER_BASE_URL = "guardian_filter_base_url"

    fun configuredBaseUrl(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_FILTER_MANIFEST_BASE_URL, null)
        return resolveCommunityBaseUrl(
            compiledBaseUrl = BuildConfig.FILTER_MANIFEST_BASE_URL,
            compiledPublicKey = BuildConfig.FILTER_MANIFEST_PUBLIC_KEY,
            savedBaseUrl = saved
        )
    }

    /**
     * Ignore legacy user-saved community origins when this APK has no pinned
     * community key and no compiled community origin. Older builds persisted
     * the Guardian-owned feed URL in this preference; carrying it across an
     * upgrade must not silently force every public filter through signed mode.
     */
    internal fun resolveCommunityBaseUrl(
        compiledBaseUrl: String,
        compiledPublicKey: String,
        savedBaseUrl: String?
    ): String {
        if (compiledBaseUrl.isBlank() && compiledPublicKey.isBlank()) return ""
        return savedBaseUrl?.takeIf { it.isNotBlank() } ?: compiledBaseUrl
    }

    /** Separate signed origin for Guardian-authored rules; it must not enable third-party signed mode. */
    fun configuredGuardianOwnedBaseUrl(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_GUARDIAN_FILTER_BASE_URL, null)
        return resolveGuardianOwnedBaseUrl(BuildConfig.FIRST_PARTY_FILTER_BASE_URL, saved)
    }

    internal fun resolveGuardianOwnedBaseUrl(compiledBaseUrl: String, savedBaseUrl: String?): String =
        savedBaseUrl?.takeIf { it.isNotBlank() } ?: compiledBaseUrl.trimEnd('/')

    fun saveGuardianOwnedBaseUrl(context: Context, value: String) {
        val normalized = parseBaseUrl(value)
        validateSignedDeliveryConfiguration(normalized, BuildConfig.FIRST_PARTY_FILTER_PUBLIC_KEY)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_GUARDIAN_FILTER_BASE_URL, normalized).apply()
    }

    fun resetGuardianOwnedBaseUrl(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_GUARDIAN_FILTER_BASE_URL).apply()
    }

    fun saveBaseUrl(context: Context, value: String) {
        val normalized = parseBaseUrl(value)
        validateSignedDeliveryConfiguration(normalized, BuildConfig.FILTER_MANIFEST_PUBLIC_KEY)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_FILTER_MANIFEST_BASE_URL, normalized).apply()
    }

    internal fun validateSignedDeliveryConfiguration(baseUrl: String, publicKey: String) {
        require(baseUrl.isNotBlank()) {
            "서명 필터 배포 서버 주소가 비어 있습니다."
        }
        require(publicKey.isNotBlank()) {
            "현재 앱 빌드에 필터 서명 공개키가 포함되지 않았습니다. 운영 서명 공개키를 포함한 APK가 필요합니다."
        }
        val decoded = try {
            java.util.Base64.getDecoder().decode(publicKey)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("앱의 필터 서명 공개키 인코딩이 올바르지 않습니다.", error)
        }
        val key = try {
            java.security.KeyFactory.getInstance("RSA")
                .generatePublic(java.security.spec.X509EncodedKeySpec(decoded)) as? java.security.interfaces.RSAPublicKey
        } catch (error: Exception) {
            throw IllegalArgumentException("앱의 필터 서명 공개키 형식이 올바르지 않습니다.", error)
        } ?: throw IllegalArgumentException("앱의 필터 서명 공개키는 RSA 키여야 합니다.")
        require(key.modulus.bitLength() >= 2048) {
            "필터 서명 공개키는 RSA 2048비트 이상이어야 합니다."
        }
    }

    fun resetBaseUrl(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_FILTER_MANIFEST_BASE_URL).apply()
    }

    /** Any half-configured signed-delivery setting must fail closed, never fall back to unsigned lists. */
    internal fun requiresSignedDelivery(baseUrl: String, publicKey: String): Boolean =
        baseUrl.isNotBlank() || publicKey.isNotBlank()

    /** Keep the first-party feed's signed state independent from community-list delivery. */
    internal fun requiresSignedDeliveryForSource(
        guardianOwnedSource: Boolean,
        communityBaseUrl: String,
        communityPublicKey: String,
        guardianBaseUrl: String,
        guardianPublicKey: String
    ): Boolean = if (guardianOwnedSource) {
        requiresSignedDelivery(guardianBaseUrl, guardianPublicKey)
    } else {
        requiresSignedDelivery(communityBaseUrl, communityPublicKey)
    }

    internal fun parseBaseUrl(value: String): String {
        val raw = value.trim().trimEnd('/')
        require(raw.isNotBlank()) { "필터 배포 서버 주소를 입력하세요." }
        val uri = try { URI(raw) } catch (error: Exception) {
            throw IllegalArgumentException("필터 서버 주소 형식이 올바르지 않습니다.", error)
        }
        require(
            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.query == null && uri.fragment == null &&
                (uri.port == -1 || uri.port in 1..65535)
        ) {
            "필터 배포 서버 주소는 인증 정보·쿼리·fragment가 없는 HTTPS 주소여야 합니다."
        }
        return uri.toASCIIString()
    }
}
