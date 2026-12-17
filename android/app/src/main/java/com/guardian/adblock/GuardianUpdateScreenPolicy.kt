package com.guardian.adblock

import java.io.File
import java.util.Locale

/**
 * Pure UI-state rules for the program update screen.
 *
 * Opening the screen never queries an update server. The user presses
 * [CHECK_BUTTON_LABEL] to perform the lookup, while a verified APK already sitting in the
 * app cache is surfaced as an install-ready version instead of a permanent loading label.
 */
internal object GuardianUpdateScreenPolicy {
    const val CHECK_BUTTON_LABEL = "업데이트 확인"
    const val IDLE_SELECTOR_LABEL = "업데이트 확인을 눌러 버전을 조회하세요"
    const val CHECK_FAILED_SELECTOR_LABEL = "버전 조회 실패 · 업데이트 확인을 다시 시도하세요"
    const val DEV_CACHE_DIRECTORY = "updates"
    const val STABLE_CACHE_DIRECTORY = "stable-updates"

    data class CachedApk(val versionCode: Int, val file: File)

    fun initialFeedback(developmentBuild: Boolean, stableUpdaterEnabled: Boolean): String = when {
        developmentBuild -> "업데이트 확인 버튼을 눌러 비공개 개발 채널의 최신 버전을 확인하세요."
        stableUpdaterEnabled -> "업데이트 확인 버튼을 눌러 최신 버전을 확인하세요."
        else -> "이 배포 유형에서는 인앱 업데이트가 비활성화되어 있습니다."
    }

    fun initialChannel(
        developmentBuild: Boolean,
        savedChannel: String?,
        explicitlySelected: Boolean
    ): String {
        val supported = if (developmentBuild) setOf("DEV", "BETA", "STABLE") else setOf("BETA", "STABLE")
        return savedChannel?.uppercase(Locale.ROOT)
            ?.takeIf { explicitlySelected && it in supported }
            ?: "STABLE"
    }

    fun cacheDirectoryName(channel: String): String =
        if (channel.equals("DEV", ignoreCase = true)) DEV_CACHE_DIRECTORY else STABLE_CACHE_DIRECTORY

    fun parseCachedVersionCode(fileName: String): Int? {
        val match = Regex("^guardian-(\\d+)\\.apk$").matchEntire(fileName) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
    }

    fun findLatestCachedApk(directory: File?, installedVersionCode: Int): CachedApk? {
        if (directory == null || !directory.isDirectory) return null
        return directory.listFiles()
            ?.filter { it.isFile }
            ?.mapNotNull { file ->
                val code = parseCachedVersionCode(file.name) ?: return@mapNotNull null
                if (code <= installedVersionCode) null else CachedApk(code, file)
            }
            ?.maxByOrNull { it.versionCode }
    }

    fun versionItem(versionName: String, versionCode: Int): GuardianDevUpdateVersion =
        GuardianDevUpdateVersion(versionName, versionCode, "", "")

    fun upToDateSelectorLabel(versionName: String): String = "현재 최신 버전 · $versionName"

    fun progressSelectorLabel(channel: String, trackName: String): String =
        "${trackName} ${channel.uppercase(Locale.ROOT)} 버전 조회 중…"

    fun downloadedFeedback(versionName: String): String =
        "$versionName 다운로드 완료 · 업데이트 설치를 누르면 시스템 설치 화면이 열립니다."

    fun selectedFeedback(versionName: String, alreadyDownloaded: Boolean): String =
        if (alreadyDownloaded) downloadedFeedback(versionName)
        else "${versionName} 선택됨 · 업데이트 확인을 눌러 다운로드합니다."
}
