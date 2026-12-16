package com.guardian.adblock

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Customer-facing updater for server-published BETA and STABLE manifests.
 * DEV remains on the administrator-only DevUpdateManager path.
 */
internal object GuardianChannelUpdateManager {
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private const val PACKAGE_NAME = "com.guardian.adblock"

    fun listAvailableVersions(
        context: Context,
        channel: String,
        track: GuardianUpdateTrack
    ): List<GuardianDevUpdateVersion> {
        require(isSupportedCustomerChannel(channel)) { "관리자 버전 목록은 BETA 또는 STABLE 채널만 지원합니다." }
        val stored = AdminChannelAuthClient.loadToken(context)
            ?: throw AdminChannelAuthenticationRequiredException()
        val activeToken = AdminChannelAuthClient.currentAccessToken(context, stored)
        val base = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context))
        val endpoint = URL(base, "/v1/admin/updates?channel=$channel&track=${track.name}")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $activeToken")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
        }
        val response = try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_RESPONSE_BYTES) { "관리자 업데이트 목록 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status == 401 || status == 403) throw AdminChannelAuthenticationRequiredException()
            check(status in 200..299) { "관리자 업데이트 목록 조회 실패: HTTP $status" }
            JSONObject(decodeLicenseApiResponseUtf8(bytes))
        } finally {
            connection.disconnect()
        }
        val updates = response.optJSONArray("updates") ?: return emptyList()
        val versionPattern = if (channel == "stable") {
            Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        } else {
            Regex("[0-9]+\\.[0-9]+\\.[0-9]+-beta(?:\\.[0-9]+)?")
        }
        return (0 until updates.length()).mapNotNull { index ->
            val item = updates.optJSONObject(index) ?: return@mapNotNull null
            val code = item.optInt("version_code", item.optInt("versionCode", 0))
            val name = item.optString("version_name", item.optString("versionName"))
            if (item.optString("channel") != channel ||
                GuardianUpdateTrack.fromName(item.optString("track")) != track ||
                !item.optBoolean("published", false) ||
                code <= BuildConfig.VERSION_CODE ||
                item.optInt("min_supported_version_code", item.optInt("minSupportedVersionCode", 0)) > BuildConfig.VERSION_CODE ||
                !versionPattern.matches(name)) return@mapNotNull null
            GuardianDevUpdateVersion(
                name,
                code,
                item.optString("release_notes", item.optString("releaseNotes")).take(2000),
                item.optString("published_at", item.optString("publishedAt"))
            )
        }.sortedByDescending { it.versionCode }.take(3)
    }

    fun checkForUpdate(
        context: Context,
        channel: String,
        track: GuardianUpdateTrack = GuardianUpdateTrack.FREE,
        selectedVersionCode: Int? = null
    ): GuardianStableUpdate? {
        require(isSupportedCustomerChannel(channel)) {
            "일반 사용자 업데이트 채널은 BETA 또는 STABLE만 선택할 수 있습니다."
        }
        require(selectedVersionCode == null || selectedVersionCode > BuildConfig.VERSION_CODE) {
            "현재 설치 버전보다 높은 버전만 선택할 수 있습니다."
        }
        val base = parseLicenseApiBaseUrl(LicenseApiClient.configuredBaseUrl(context))
        val endpoint = URL(base, buildManifestPath(channel, track, selectedVersionCode))
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
            if (track == GuardianUpdateTrack.PAID) {
                LicenseEntitlementStore.updateAuthorizationHeaders(context).forEach { (name, value) ->
                    setRequestProperty(name, value)
                }
            }
            // Admin development builds may inspect private BETA manifests.
            // Without a verified admin session the server exposes only BETA
            // releases explicitly approved for public users.
            if (BuildConfig.DEBUG && (channel == "beta" || channel == "stable")) {
                val adminToken = runCatching {
                    val stored = AdminChannelAuthClient.loadToken(context) ?: return@runCatching null
                    AdminChannelAuthClient.currentAccessToken(context, stored)
                }.getOrNull()
                if (!adminToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $adminToken")
                }
            }
        }
        val body = try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_RESPONSE_BYTES) {
                        "업데이트 manifest 응답이 너무 큽니다."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status == 401 || status == 403) {
                throw IllegalStateException(
                    if (track == GuardianUpdateTrack.PAID) "유료 라이선스 인증이 만료되었거나 서버에서 해지되었습니다."
                    else "업데이트 채널에 접근할 권한이 없습니다."
                )
            }
            check(status in 200..299) { "업데이트 확인 실패: HTTP $status" }
            decodeLicenseApiResponseUtf8(bytes)
        } finally {
            connection.disconnect()
        }

        return parseManifestUpdate(
            body = body,
            channel = channel,
            track = track,
            selectedVersionCode = selectedVersionCode,
            installedVersionCode = BuildConfig.VERSION_CODE,
            apiBase = base
        )
    }

    /**
     * Validates a `/v1/updates` manifest body for the installed build.
     *
     * The server returns the highest published manifest for the channel even when that
     * version is already installed, so a manifest that is not newer than the installed
     * build resolves to `null` (up to date) instead of a validation failure.
     */
    internal fun parseManifestUpdate(
        body: String,
        channel: String,
        track: GuardianUpdateTrack,
        selectedVersionCode: Int?,
        installedVersionCode: Int,
        apiBase: URL
    ): GuardianStableUpdate? {
        val update = JSONObject(body).optJSONObject("update") ?: return null
        require(update.optString("channel") == channel) { "업데이트 채널이 요청과 일치하지 않습니다." }
        require(GuardianUpdateTrack.fromName(update.optString("track")) == track) {
            "업데이트 제품 구분이 요청과 일치하지 않습니다."
        }
        require(update.optString("packageName", PACKAGE_NAME) == PACKAGE_NAME) {
            "업데이트 패키지 ID가 Guardian과 다릅니다."
        }
        val versionCode = update.optInt("versionCode", 0)
        val versionName = update.optString("versionName")
        when (GuardianChannelManifestPolicy.versionDecision(
            publishedVersionCode = versionCode,
            installedVersionCode = installedVersionCode,
            selectedVersionCode = selectedVersionCode
        )) {
            ChannelManifestVersionDecision.UP_TO_DATE -> return null
            ChannelManifestVersionDecision.MISMATCH -> throw IllegalArgumentException(
                "업데이트 버전이 현재 설치 버전 또는 선택한 버전과 일치하지 않습니다."
            )
            ChannelManifestVersionDecision.UPDATE_AVAILABLE -> Unit
        }
        require(update.optInt("minSupportedVersionCode", 0) <= installedVersionCode) {
            "이 업데이트는 현재 설치 버전에서 직접 적용할 수 없습니다."
        }
        val expectedName = if (channel == "stable") {
            Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        } else {
            Regex("[0-9]+\\.[0-9]+\\.[0-9]+-beta(?:\\.[0-9]+)?")
        }
        require(expectedName.matches(versionName)) { "업데이트 버전 이름 형식이 채널과 일치하지 않습니다." }
        val digest = update.optString("sha256").lowercase()
        val signer = update.optString("signerSha256").lowercase()
        val size = update.optLong("sizeBytes", 0L)
        val apkUrl = update.optString("apkUrl")
        require(digest.matches(Regex("[a-f0-9]{64}"))) { "업데이트 SHA-256 형식이 올바르지 않습니다." }
        require(signer.matches(Regex("[a-f0-9]{64}"))) { "업데이트 서명 지문 형식이 올바르지 않습니다." }
        require(size in 1..150L * 1024L * 1024L) { "업데이트 APK 크기가 허용 범위를 벗어났습니다." }
        require(isPrivateUpdateDownloadUrl(apkUrl, apiBase)) { "업데이트 다운로드 주소가 Guardian 업데이트 서버가 아닙니다." }
        return GuardianStableUpdate(
            versionName = versionName,
            versionCode = versionCode,
            sha256 = digest,
            signerSha256 = signer,
            apkUrl = apkUrl,
            notes = update.optString("releaseNotes").take(3000)
        )
    }

    internal fun buildManifestPath(
        channel: String,
        track: GuardianUpdateTrack,
        selectedVersionCode: Int?
    ): String {
        val query = buildList {
            add("track=" + track.name)
            selectedVersionCode?.let { add("versionCode=$it") }
        }.joinToString("&")
        return "/v1/updates/$channel?$query"
    }

    internal fun isSupportedCustomerChannel(channel: String): Boolean =
        channel == "beta" || channel == "stable"

    internal fun isPrivateUpdateDownloadUrl(address: String, apiBase: URL): Boolean = runCatching {
        val uri = java.net.URI(address)
        // Object storage may use a separate host from the API. The URL is
        // issued only after server-side authorization; APK SHA-256 and signer
        // are verified again before installation.
        uri.scheme.equals("https", true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null &&
            uri.path.isNotBlank()
    }.getOrDefault(false)
}
