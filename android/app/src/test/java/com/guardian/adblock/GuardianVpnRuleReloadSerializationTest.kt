package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression coverage for serializing VPN filter rule reloads.
 *
 * Concurrent reload requests (profile switches, settings changes) previously
 * each spawned a new thread and could race with startup loading, parsing the
 * same large feeds in parallel. These contract checks keep the reload path on
 * one dedicated executor and keep startup loading serialized with it.
 */
class GuardianVpnRuleReloadSerializationTest {
    private fun vpnServiceSource(): String {
        val candidates = listOf(
            File("src/main/java/com/guardian/adblock/GuardianVpnService.kt"),
            File("android/app/src/main/java/com/guardian/adblock/GuardianVpnService.kt")
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("GuardianVpnService.kt source was not found from the Gradle test working directory")
    }

    private fun section(source: String, startMarker: String, endMarker: String): String {
        val start = source.indexOf(startMarker)
        require(start >= 0) { "Start marker not found: $startMarker" }
        val end = source.indexOf(endMarker, start + startMarker.length)
        require(end > start) { "End marker not found after $startMarker: $endMarker" }
        return source.substring(start, end)
    }

    private fun reloadBranch(source: String): String =
        section(source, "ACTION_RELOAD_RULES -> {", "ACTION_CONTEXT_PROFILE_REFRESH -> {")

    private fun executorDeclaration(source: String): String =
        section(source, "private val ruleReloadExecutor =", "@Volatile private var lastStartId")

    private fun onDestroyBody(source: String): String =
        section(source, "override fun onDestroy()", "super.onDestroy()")

    @Test
    fun reloadRequestsAreQueuedOnADedicatedSingleThreadDaemonExecutor() {
        val source = vpnServiceSource()
        val executor = executorDeclaration(source)

        assertTrue(
            "Filter reloads must share one single-thread executor",
            executor.contains("Executors.newSingleThreadExecutor")
        )
        assertTrue(
            "Reload executor thread must be named for diagnostics",
            executor.contains("Thread(task, \"guardian-filter-reload\")")
        )
        assertTrue("Reload executor thread must not keep the process alive", executor.contains("isDaemon = true"))
    }

    @Test
    fun reloadRequestsNoLongerSpawnAnAdHocThreadPerRequest() {
        val source = vpnServiceSource()
        val branch = reloadBranch(source)

        assertTrue(
            "ACTION_RELOAD_RULES must enqueue reloadUserRules() on ruleReloadExecutor",
            branch.contains("ruleReloadExecutor.execute { reloadUserRules() }")
        )
        assertFalse(
            "ACTION_RELOAD_RULES must not spawn an ad-hoc reload thread",
            branch.contains("thread(")
        )
        assertFalse(
            "The ad-hoc guardian-vpn-rule-reload thread must be gone",
            source.contains("guardian-vpn-rule-reload")
        )
    }

    @Test
    fun rejectedReloadRequestIsCaughtAndLoggedSafely() {
        val branch = reloadBranch(vpnServiceSource())

        assertTrue(
            "Queue submission failure (e.g. executor shut down) must be caught",
            branch.contains("runCatching { ruleReloadExecutor.execute { reloadUserRules() } }")
        )
        assertTrue("Queue failure must go through onFailure", branch.contains(".onFailure { error ->"))
        assertTrue(
            "Queue failure log must use the safe failure summary code",
            branch.contains("SafeFailureSummary.codeFor(error)")
        )
        assertTrue("Queue failure must be logged as a warning", branch.contains("android.util.Log.w("))
    }

    @Test
    fun startupRuleLoadingIsSynchronizedWithReloads() {
        val source = vpnServiceSource()

        assertTrue(
            "loadConfiguredRules must be @Synchronized so startup and reload parsing never overlap",
            Regex("@Synchronized\\s+private fun loadConfiguredRules\\(\\)").containsMatchIn(source)
        )
        assertTrue(
            "reloadUserRules must still load rules through the synchronized loader",
            Regex("private fun reloadUserRules\\(\\)[\\s\\S]*?loadConfiguredRules\\(\\)")
                .containsMatchIn(source)
        )
    }

    @Test
    fun serviceDestroyShutsDownTheReloadExecutor() {
        val destroy = onDestroyBody(vpnServiceSource())

        assertTrue(
            "onDestroy must shut down ruleReloadExecutor so the reload thread does not leak",
            destroy.contains("ruleReloadExecutor.shutdownNow()")
        )
    }
}
