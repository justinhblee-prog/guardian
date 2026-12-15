package com.guardian.adblock

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterSourceCacheCleanupTest {
    @Test
    fun deletesOnlyFilterCacheGenerationsAndKeepsAntiRollbackAndUserFiles() {
        val directory = Files.createTempDirectory("guardian-filter-source-cleanup").toFile()
        val cacheNames = listOf(
            "adguard_dns_filter.txt",
            "stevenblack_suspicious_hosts.txt",
            "hagezi_threat_intelligence.txt",
            "awavenue_android_ads.txt",
            "guardian_base_filter.txt"
        )
        cacheNames.forEach { name ->
            File(directory, name).writeText("cache")
            File(directory, "$name.bak").writeText("backup")
            File(directory, "$name.tmp").writeText("temporary")
        }
        val antiRollback = File(directory, "manifest_timestamps.properties").apply {
            writeText("main=12345")
        }
        val userRules = File(directory, "user_rules.txt").apply { writeText("allow example.com") }

        val deleted = FilterListManager.deleteCacheArtifacts(directory, cacheNames)

        assertEquals(15, deleted)
        cacheNames.forEach { name ->
            assertFalse(File(directory, name).exists())
            assertFalse(File(directory, "$name.bak").exists())
            assertFalse(File(directory, "$name.tmp").exists())
        }
        assertTrue(antiRollback.exists())
        assertEquals("main=12345", antiRollback.readText())
        assertTrue(userRules.exists())
        assertEquals("allow example.com", userRules.readText())
    }

    @Test
    fun rejectsUnknownCacheNamesBeforeDeletingAnyFile() {
        val directory = Files.createTempDirectory("guardian-filter-source-cleanup-invalid").toFile()
        val unrelated = File(directory, "unrelated.txt").apply { writeText("keep") }

        try {
            FilterListManager.deleteCacheArtifacts(directory, listOf("unrelated.txt"))
            throw AssertionError("Unknown cache name must be rejected")
        } catch (_: IllegalArgumentException) {
        }

        assertTrue(unrelated.exists())
        assertEquals("keep", unrelated.readText())
    }
}
