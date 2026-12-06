package com.guardian.adblock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal data class GuardianDevUpdateVersion(
    val versionName: String,
    val versionCode: Int,
    val releaseNotes: String,
    val publishedAt: String,
    val channel: String = "dev"
) {
    override fun toString(): String = "$versionName  ·  #$versionCode"
}

internal data class GuardianDevUpdate(
    val versionName: String,
    val versionCode: Int,
    val sha256: String,
    val signerSha256: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val notes: String,
    val channel: String = "dev"
)

internal object GuardianUpdateChannelPolicy {
    fun availableChannels(): List<String> = listOf("stable", "beta", "dev")

    fun isSelectable(channel: String, adminSessionAvailable: Boolean): Boolean =
        channel == "stable" || (adminSessionAvailable && (channel == "beta" || channel == "dev"))

    fun label(channel: String): String = when (channel) {
        "stable" -> "공식 (Stable)"
        "beta" -> "베타 (Beta)"
        "dev" -> "개발판 (Dev)"
        else -> "알 수 없는 채널"
    }
}

internal object DevUpdateManager {
    private const val PACKAGE_NAME = "com.guardian.adblock"
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L

    internal fun isSelectablePrivateVersion(
        channel: String,
        published: Boolean,
        versionCode: Int,
        versionName: String,
        installedVersionCode: Int,
        minSupportedVersionCode: Int = 0
    ): Boolean {
        val validName = when (channel) {
            "beta" -> versionName.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+-beta(?:\\.[0-9]+)?"))
            "dev" -> versionName.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+-dev"))
            else -> false
        }
        return validName && published && versionCode > installedVersionCode &&
            minSupportedVersionCode <= installedVersionCode
    }

    internal fun isNewerMatchingRelease(installedVersionCode: Int, tagVersion: Int, manifestVersionCode: Int): Boolean =
        tagVersion > installedVersionCode && manifestVersionCode == tagVersion

    internal fun isSelectableDevVersion(
        channel: String,
        published: Boolean,
        versionCode: Int,
        versionName: String,
        installedVersionCode: Int,
        minSupportedVersionCode: Int = 0
    ): Boolean = isSelectablePrivateVersion(
        "dev", published, versionCode, versionName, installedVersionCode, minSupportedVersionCode
    )

    fun listAvailableVersions(context: Context, channel: String = "dev"): List<GuardianDevUpdateVersion> {
        require(channel == "beta" || channel == "dev") { "비공개 업데이트 채널이 올바르지 않습니다." }
        val base = LicenseApiClient.configuredBaseUrl(context).trim()
        require(base.isNotBlank()) { "비공개 업데이트 서버 주소가 설정되지 않았습니다." }
        val token = AdminChannelAuthClient.loadToken(context) ?: throw AdminChannelAuthenticationRequiredException()
        val activeToken = AdminChannelAuthClient.currentAccessToken(context, token)
        val endpoint = URL(parseLicenseApiBaseUrl(base).toExternalForm().trimEnd('/') + "/v1/admin/updates?channel=$channel")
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
                    check(output.size() + count <= 64 * 1024) { "개발 버전 목록 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status == 401 || status == 403) throw AdminChannelAuthenticationRequiredException()
            check(status in 200..299) { "개발 버전 목록 조회 실패: HTTP $status" }
            JSONObject(bytes.toString(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
        return parseAvailableVersions(response.toString(), BuildConfig.VERSION_CODE, channel)
    }

    internal fun parseAvailableVersions(
        responseBody: String, installedVersionCode: Int, channel: String = "dev"
    ): List<GuardianDevUpdateVersion> {
        val updates = JSONObject(responseBody).optJSONArray("updates") ?: return emptyList()
        return (0 until updates.length()).mapNotNull { index ->
            val item = updates.optJSONObject(index) ?: return@mapNotNull null
            val code = item.optInt("version_code", item.optInt("versionCode", 0))
            val name = item.optString("version_name", item.optString("versionName"))
            val itemChannel = item.optString("channel")
            if (itemChannel != channel || !isSelectablePrivateVersion(
                    itemChannel, item.optBoolean("published", false), code, name, installedVersionCode,
                    item.optInt("min_supported_version_code", item.optInt("minSupportedVersionCode", 0))
                )) return@mapNotNull null
            GuardianDevUpdateVersion(
                name, code, item.optString("release_notes", item.optString("releaseNotes")).take(2000),
                item.optString("published_at", item.optString("publishedAt")), itemChannel
            )
        }.sortedByDescending { it.versionCode }
    }

    fun checkForUpdate(
        context: Context, selectedVersionCode: Int? = null, channel: String = "dev"
    ): GuardianDevUpdate? {
        require(channel == "beta" || channel == "dev") { "비공개 업데이트 채널이 올바르지 않습니다." }
        val base = LicenseApiClient.configuredBaseUrl(context).trim()
        require(base.isNotBlank()) { "비공개 업데이트 서버 주소가 설정되지 않았습니다. 관리자 서버 설정을 확인하세요." }
        val token = AdminChannelAuthClient.loadToken(context)
            ?: throw AdminChannelAuthenticationRequiredException()
        val activeToken = AdminChannelAuthClient.currentAccessToken(context, token)
        val apiBase = parseLicenseApiBaseUrl(base).toExternalForm().trimEnd('/')
        require(selectedVersionCode == null || selectedVersionCode > BuildConfig.VERSION_CODE) {
            "현재 설치 버전보다 높은 버전만 선택할 수 있습니다."
        }
        val versionQuery = selectedVersionCode?.let { "?versionCode=$it" }.orEmpty()
        val endpoint = URL("$apiBase/v1/updates/$channel$versionQuery")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $activeToken")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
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
                    check(output.size() + count <= 64 * 1024) { "개발 업데이트 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            if (status == 401 || status == 403) {
                throw AdminChannelAuthenticationRequiredException()
            }
            check(status in 200..299) { "개발 업데이트 확인 실패: HTTP $status" }
            bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
        val update = JSONObject(body).optJSONObject("update") ?: return null
        if (update.optString("channel") != channel) return null
        if (update.optString("packageName", PACKAGE_NAME) != PACKAGE_NAME) return null
        val versionCode = update.optInt("versionCode", 0)
        if (!isNewerMatchingRelease(BuildConfig.VERSION_CODE, versionCode, versionCode)) return null

        val versionName = update.optString("versionName")
        val minSupportedVersionCode = update.optInt("minSupportedVersionCode", 1)
        require(isSelectablePrivateVersion(
            channel, true, versionCode, versionName, BuildConfig.VERSION_CODE, minSupportedVersionCode
        )) {
            "비공개 업데이트 버전 형식 또는 최소 지원 버전이 올바르지 않습니다."
        }
        val digest = update.optString("sha256").lowercase()
        val signer = update.optString("signerSha256").lowercase()
        val sizeBytes = update.optLong("sizeBytes", 0L)
        require(digest.matches(Regex("[a-f0-9]{64}"))) { "업데이트 SHA-256 형식이 올바르지 않습니다." }
        require(signer.matches(Regex("[a-f0-9]{64}"))) { "업데이트 서명 지문 형식이 올바르지 않습니다." }
        require(sizeBytes in 1..MAX_APK_BYTES) { "업데이트 APK 크기가 허용 범위를 벗어났습니다." }
        val apkUrl = update.optString("apkUrl")
        require(isSecureDownloadUrl(apkUrl)) { "비공개 업데이트 APK 주소가 안전한 HTTPS 주소가 아닙니다." }
        return GuardianDevUpdate(
            versionName = versionName,
            versionCode = versionCode,
            sha256 = digest,
            signerSha256 = signer,
            apkUrl = apkUrl,
            sizeBytes = sizeBytes,
            notes = update.optString("releaseNotes").take(2000),
            channel = channel
        )
    }

    internal fun isSecureDownloadUrl(address: String): Boolean = runCatching {
        val uri = java.net.URI(address)
        uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null
    }.getOrDefault(false)

    fun download(context: Context, update: GuardianDevUpdate): File {
        require(update.signerSha256 == installedSignerSha256(context)) {
            "업데이트 서명 인증서가 현재 설치된 앱과 다릅니다. 설치를 중단했습니다."
        }
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(directory, "guardian-${update.versionCode}.apk")
        val connection = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
            setRequestProperty("Accept", "application/vnd.android.package-archive")
        }
        try {
            connection.connect()
            check(isSecureDownloadUrl(connection.url.toExternalForm())) { "APK 다운로드가 안전하지 않은 서버로 리디렉션되었습니다." }
            check(connection.responseCode in 200..299) { "APK 다운로드 실패: HTTP ${connection.responseCode}" }
            val expectedLength = connection.contentLengthLong
            check(expectedLength == update.sizeBytes && expectedLength in 1..MAX_APK_BYTES) { "APK 파일 크기가 게시된 메타데이터와 일치하지 않습니다." }
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= MAX_APK_BYTES) { "APK 파일이 너무 큽니다." }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                    check(total == expectedLength) { "APK 다운로드 크기가 일치하지 않습니다." }
                }
            }
        } catch (error: Exception) {
            target.delete()
            throw error
        } finally {
            connection.disconnect()
        }
        val actual = sha256(target)
        if (!actual.equals(update.sha256, ignoreCase = true)) {
            target.delete()
            error("다운로드한 APK의 SHA-256 검증에 실패했습니다.")
        }
        verifyDownloadedPackage(context, target, update)
        return target
    }

    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    internal fun isGuardianReleaseAssetUrl(address: String): Boolean = runCatching {
        val uri = java.net.URI(address)
        uri.scheme.equals("https", true) &&
            uri.host.equals("github.com", true) &&
            uri.path.startsWith("/justinhblee-prog/guardian/releases/download/") &&
            uri.userInfo == null && uri.query == null && uri.fragment == null
    }.getOrDefault(false)

    private fun isAllowedHttpsHost(url: URL): Boolean =
        url.protocol.equals("https", true) &&
            (url.host.equals("api.github.com", true) ||
                url.host.equals("raw.githubusercontent.com", true) ||
                url.host.equals("github.com", true) ||
                url.host.equals("release-assets.githubusercontent.com", true) ||
                url.host.equals("objects.githubusercontent.com", true))

    private fun isAllowedReleaseDownloadHost(url: URL): Boolean =
        isAllowedHttpsHost(url) && !url.host.equals("api.github.com", true)

    private fun verifyDownloadedPackage(context: Context, apk: File, update: GuardianDevUpdate) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("다운로드한 파일이 유효한 Android APK가 아닙니다.")
        check(info.packageName == PACKAGE_NAME) { "다운로드한 APK의 패키지 ID가 Guardian과 다릅니다." }
        val archiveVersionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
        check(archiveVersionCode == update.versionCode) { "다운로드한 APK의 versionCode가 manifest와 다릅니다." }
        check(info.versionName == update.versionName) { "다운로드한 APK의 versionName이 manifest와 다릅니다." }
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else {
            @Suppress("DEPRECATION") info.signatures
        } ?: error("다운로드한 APK의 서명 정보를 읽을 수 없습니다.")
        val certificate = signatures.firstOrNull()?.toByteArray()
            ?: error("다운로드한 APK의 서명 인증서가 없습니다.")
        val actualSigner = MessageDigest.getInstance("SHA-256").digest(certificate)
            .joinToString("") { "%02x".format(it) }
        check(actualSigner.equals(update.signerSha256, true)) {
            "다운로드한 APK의 서명 인증서가 manifest와 일치하지 않습니다."
        }
        check(actualSigner == installedSignerSha256(context)) {
            "다운로드한 APK의 서명 인증서가 설치된 앱과 다릅니다."
        }
    }

    private fun installedSignerSha256(context: Context): String {
        val signingFlag = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName, PackageManager.PackageInfoFlags.of(signingFlag.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, signingFlag)
        }
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: error("현재 설치된 앱의 서명 정보를 읽을 수 없습니다.")
        val cert = signatures.firstOrNull()?.toByteArray()
            ?: error("현재 설치된 앱의 서명 인증서가 없습니다.")
        return MessageDigest.getInstance("SHA-256").digest(cert)
            .joinToString("") { "%02x".format(it) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readHttps(address: String, maxBytes: Int): String {
        require(address.startsWith("https://", ignoreCase = true)) { "업데이트 서버는 HTTPS만 허용합니다." }
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Guardian-AdBlock-Android")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            connection.connect()
            check(isAllowedHttpsHost(connection.url)) { "업데이트 확인 요청이 허용되지 않은 서버로 리디렉션되었습니다." }
            check(connection.responseCode in 200..299) { "업데이트 확인 실패: HTTP ${connection.responseCode}" }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= maxBytes) { "업데이트 응답이 너무 큽니다." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
