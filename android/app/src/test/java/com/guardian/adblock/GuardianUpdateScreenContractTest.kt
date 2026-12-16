package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuardianUpdateScreenContractTest {
    private fun sourceFile(relativePath: String): String {
        val candidates = listOf(
            File("src/main/java/com/guardian/adblock/$relativePath"),
            File("android/app/src/main/java/com/guardian/adblock/$relativePath")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("$relativePath source was not found from the Gradle test working directory")
    }

    private fun updateScreenSource(): String {
        val source = sourceFile("MainActivity.kt")
        val start = source.indexOf("private fun buildUpdates(")
        require(start >= 0) { "buildUpdates implementation was not found" }
        val end = source.indexOf("private fun buildPrivateChannelAuthSection(", start + 1)
        require(end > start) { "buildUpdates function boundary was not found" }
        return source.substring(start, end)
    }

    @Test
    fun openingTheUpdateScreenDoesNotTriggerAnAutomaticLookup() {
        val screen = updateScreenSource()
        assertFalse("Update screen must not auto-click its check button", screen.contains("checkButton.post"))
        assertFalse("Update screen must not call performClick on entry", screen.contains("checkButton.performClick()"))
        assertFalse("There must be no throttled automatic settings update check", screen.contains("postSettingsUpdateCheck("))
        assertTrue(screen.contains("업데이트 확인’ 버튼을 눌렀을 때만 실행됩니다"))
    }

    @Test
    fun checkButtonIsLabeledForManualLookup() {
        val screen = updateScreenSource()
        assertTrue(screen.contains("text = \"업데이트 확인\""))
        assertTrue(screen.contains("DevUpdateManager.checkForUpdate(this@MainActivity"))
        assertTrue(screen.contains("GuardianChannelUpdateManager.checkForUpdate("))
    }

    @Test
    fun selectorNeverStaysOnAnAutomaticLookupPlaceholder() {
        val screen = updateScreenSource()
        val policy = sourceFile("GuardianUpdateScreenPolicy.kt")
        assertFalse(screen.contains("최신 버전 자동 조회 중"))
        assertFalse(policy.contains("최신 버전 자동 조회 중"))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.findLatestCachedApk("))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.IDLE_SELECTOR_LABEL"))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.versionItem("))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.upToDateSelectorLabel("))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.CHECK_FAILED_SELECTOR_LABEL"))
        assertTrue(screen.contains("GuardianUpdateScreenPolicy.downloadedFeedback("))
    }

    @Test
    fun installStillRequiresTheExplicitInstallButton() {
        val screen = updateScreenSource()
        assertTrue(screen.contains("installButton.setOnClickListener {"))
        val beforeInstall = screen.split("installButton.setOnClickListener {", limit = 2)[0]
        assertFalse(beforeInstall.contains(".install("))
    }
}
