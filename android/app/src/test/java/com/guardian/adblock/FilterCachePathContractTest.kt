package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FilterCachePathContractTest {
    @Test
    fun securityFeedUsesCanonicalCacheFileInsteadOfLegacyMigrationFile() {
        assertEquals("stevenblack_suspicious_hosts.txt", FilterListManager.SECURITY_CACHE_FILE)
        assertNotEquals("hagezi_threat_intelligence.txt", FilterListManager.SECURITY_CACHE_FILE)
    }

    @Test
    fun allOptionalFeedCacheNamesAreExplicitAndDistinct() {
        val names = setOf(
            FilterListManager.CACHE_FILE,
            FilterListManager.SECURITY_CACHE_FILE,
            FilterListManager.ANDROID_ADS_CACHE_FILE,
            FilterListManager.GUARDIAN_BASE_CACHE_FILE
        )

        assertEquals(4, names.size)
    }
}
