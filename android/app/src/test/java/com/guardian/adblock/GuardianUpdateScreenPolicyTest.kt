package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GuardianUpdateScreenPolicyTest {
    @Test
    fun parsesOnlyGuardianVersionedCacheFileNames() {
        assertEquals(4056, GuardianUpdateScreenPolicy.parseCachedVersionCode("guardian-4056.apk"))
        assertNull(GuardianUpdateScreenPolicy.parseCachedVersionCode("guardian-0.apk"))
        assertNull(GuardianUpdateScreenPolicy.parseCachedVersionCode("guardian-latest.apk"))
        assertNull(GuardianUpdateScreenPolicy.parseCachedVersionCode("other-4056.apk"))
        assertNull(GuardianUpdateScreenPolicy.parseCachedVersionCode("guardian-4056.apk.tmp"))
    }

    @Test
    fun findsNewestCachedApkNewerThanInstalledVersion() {
        val directory = Files.createTempDirectory("guardian-update-cache").toFile()
        try {
            File(directory, "guardian-4054.apk").writeText("old")
            File(directory, "guardian-4056.apk").writeText("newer")
            File(directory, "guardian-4055.apk").writeText("installed")
            File(directory, "guardian-beta.apk").writeText("ignored")
            File(directory, "notes.txt").writeText("ignored")

            val latest = GuardianUpdateScreenPolicy.findLatestCachedApk(directory, installedVersionCode = 4055)
            assertNotNull(latest)
            assertEquals(4056, latest!!.versionCode)
            assertEquals("guardian-4056.apk", latest.file.name)

            assertNull(GuardianUpdateScreenPolicy.findLatestCachedApk(directory, installedVersionCode = 4056))
            assertNull(GuardianUpdateScreenPolicy.findLatestCachedApk(null, installedVersionCode = 4055))
            assertNull(
                GuardianUpdateScreenPolicy.findLatestCachedApk(
                    File(directory, "missing"), installedVersionCode = 4055
                )
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun defaultsToStableUntilTheUserExplicitlyChoosesAnAdminChannel() {
        assertEquals("STABLE", GuardianUpdateScreenPolicy.initialChannel(true, null, false))
        assertEquals("STABLE", GuardianUpdateScreenPolicy.initialChannel(false, null, false))
        // Old installations may have auto-persisted DEV during spinner initialization.
        assertEquals("STABLE", GuardianUpdateScreenPolicy.initialChannel(true, "DEV", false))
        assertEquals("STABLE", GuardianUpdateScreenPolicy.initialChannel(false, "DEV", true))
        assertEquals("DEV", GuardianUpdateScreenPolicy.initialChannel(true, "DEV", true))
        assertEquals("BETA", GuardianUpdateScreenPolicy.initialChannel(true, "BETA", true))
        assertEquals("STABLE", GuardianUpdateScreenPolicy.initialChannel(true, "INVALID", true))
    }

    @Test
    fun selectsCacheDirectoryByUpdateChannel() {
        assertEquals("updates", GuardianUpdateScreenPolicy.cacheDirectoryName("DEV"))
        assertEquals("updates", GuardianUpdateScreenPolicy.cacheDirectoryName("dev"))
        assertEquals("stable-updates", GuardianUpdateScreenPolicy.cacheDirectoryName("BETA"))
        assertEquals("stable-updates", GuardianUpdateScreenPolicy.cacheDirectoryName("STABLE"))
    }

    @Test
    fun initialFeedbackNeverClaimsAnAutomaticLookup() {
        val development = GuardianUpdateScreenPolicy.initialFeedback(true, false)
        assertTrue(development.contains("업데이트 확인 버튼을 눌러"))
        assertTrue(development.contains("비공개 개발"))
        val stable = GuardianUpdateScreenPolicy.initialFeedback(false, true)
        assertTrue(stable.contains("업데이트 확인 버튼을 눌러"))
        val disabled = GuardianUpdateScreenPolicy.initialFeedback(false, false)
        assertTrue(disabled.contains("비활성화"))
        for (message in listOf(development, stable, disabled)) {
            assertFalse(message.contains("화면 진입 시"))
            assertFalse(message.contains("자동 확인"))
        }
    }

    @Test
    fun selectorAndStatusLabelsDescribeIdleCheckingAndReadyStates() {
        assertTrue(GuardianUpdateScreenPolicy.CHECK_BUTTON_LABEL == "업데이트 확인")
        assertTrue(GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL.contains("업데이트 확인"))
        assertFalse(GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL.contains("조회 중"))
        assertTrue(GuardianUpdateScreenPolicy.CHECK_FAILED_SELECTOR_LABEL.contains("조회 실패"))
        assertTrue(GuardianUpdateScreenPolicy.upToDateSelectorLabel("0.7.146-dev").contains("현재 최신 버전"))
        assertTrue(GuardianUpdateScreenPolicy.upToDateSelectorLabel("0.7.146-dev").contains("0.7.146-dev"))
        assertTrue(GuardianUpdateScreenPolicy.progressSelectorLabel("dev", "FREE").contains("버전 조회 중"))
        assertTrue(GuardianUpdateScreenPolicy.downloadedFeedback("0.7.147-dev").contains("다운로드 완료"))
        assertTrue(GuardianUpdateScreenPolicy.downloadedFeedback("0.7.147-dev").contains("0.7.147-dev"))
        assertTrue(GuardianUpdateScreenPolicy.selectedFeedback("0.7.147-dev", false).contains("업데이트 확인"))
        assertEquals(
            GuardianUpdateScreenPolicy.downloadedFeedback("0.7.147-dev"),
            GuardianUpdateScreenPolicy.selectedFeedback("0.7.147-dev", true)
        )
    }

    @Test
    fun versionItemShowsTheActualVersionNameAndCode() {
        val item = GuardianUpdateScreenPolicy.versionItem("0.7.147-dev", 4057)
        assertEquals("0.7.147-dev", item.versionName)
        assertEquals(4057, item.versionCode)
        assertTrue(item.toString().contains("0.7.147-dev"))
        assertTrue(item.toString().contains("4057"))
    }
}
