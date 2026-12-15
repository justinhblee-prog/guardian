package com.guardian.adblock

import org.junit.Assert.*
import org.junit.Test

class FilterListProfilesTest {
    @Test fun exposesDistinctOfficialDnsFilterProfiles() {
        val profiles = FilterListManager.availableProfiles()
        assertEquals(5, profiles.size)
        assertEquals(5, profiles.map { it.key }.distinct().size)
        assertEquals("adguard", profiles.first().key)
        assertTrue(profiles.all { it.url.startsWith("https://adguardteam.github.io/HostlistsRegistry/assets/filter_") })
    }

    @Test fun hageziProUsesTheOfficialHostlistsRegistryFeedAndStrictThreshold() {
        val profile = FilterListManager.availableProfiles().single { it.key == "hagezi_pro" }
        assertEquals(
            "https://adguardteam.github.io/HostlistsRegistry/assets/filter_48.txt",
            profile.url
        )
        assertTrue("HaGeZi Pro · 매우 강력" in profile.label)
        assertTrue("HaGeZi Pro must reject truncated or unrelated feeds", profile.minimumRules >= 10_000)
    }

    @Test fun everyProfileHasAReasonableMinimumValidationThreshold() {
        FilterListManager.availableProfiles().forEach { profile ->
            assertTrue(profile.minimumRules >= 100)
            assertTrue(profile.label.isNotBlank())
        }
    }

    @Test fun strictProfilesAreAvailableAsExplicitChoices() {
        val keys = FilterListManager.availableProfiles().map { it.key }.toSet()
        assertTrue("oisd_big" in keys)
        assertTrue("hagezi_normal" in keys)
        assertTrue("hagezi_pro" in keys)
    }
    @Test fun cacheMustExistAndMeetTheSelectedProfilesMinimumRuleCount() {
        assertFalse(FilterListManager.isCacheValid(false, 5000, 1000))
        assertFalse(FilterListManager.isCacheValid(true, 999, 1000))
        assertTrue(FilterListManager.isCacheValid(true, 1000, 1000))
        assertFalse(FilterListManager.isCacheValid(true, 100, 0))
    }

    @Test fun protectionRequiresCacheForTheCurrentlySelectedProfile() {
        assertTrue(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard"))
        assertFalse(FilterListManager.isProfileCacheCurrent(false, "adguard", "adguard"))
        assertFalse(FilterListManager.isProfileCacheCurrent(true, "hagezi_pro", "adguard"))
    }
    @Test fun enabledAndroidAppAdsFilterRequiresItsOwnCachedList() {
        assertTrue(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", false, false, false, false))
        assertTrue(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", false, true, true, true))
        assertFalse(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", false, true, true, false))
    }

    @Test fun optionalSecurityFeedUrlsMustContainImmutableRawGithubCommitPins() {
        listOf(FilterListManager.SECURITY_FILTER_URL, FilterListManager.ANDROID_ADS_URL).forEach { url ->
            assertTrue(url.startsWith("https://raw.githubusercontent.com/"))
            assertTrue(Regex("/[0-9a-f]{40}/").containsMatchIn(url))
            assertFalse(url.contains("@latest"))
        }
    }

    @Test fun optionalSecurityFeedsUseTheSameImmutableUpstreamCommitsAsThePublisherManifest() {
        assertEquals(
            "https://raw.githubusercontent.com/StevenBlack/hosts/a487e56cbcf32ba9ee9b52183d45361d289b5c12/data/StevenBlack/hosts",
            FilterListManager.SECURITY_FILTER_URL
        )
        assertEquals(
            "https://raw.githubusercontent.com/TG-Twilight/AWAvenue-Ads-Rule/b70d71b65b83e0c152641bb6bb4dcf5375e286b7/Filters/AWAvenue-Ads-Rule-Adguard.txt",
            FilterListManager.ANDROID_ADS_URL
        )
        assertFalse(FilterListManager.SECURITY_FILTER_URL.contains("@latest"))
        assertFalse(FilterListManager.ANDROID_ADS_URL.endsWith("/filter_53.txt"))
        assertTrue(FilterListManager.MIN_SECURITY_BLOCKS >= 2500)
        assertTrue(FilterListManager.MIN_ANDROID_ADS_BLOCKS >= 100)
    }

    @Test fun enabledSecurityProtectionRequiresItsOwnCachedList() {
        assertTrue(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", false, false))
        assertTrue(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", true, true))
        assertFalse(FilterListManager.isProfileCacheCurrent(true, "adguard", "adguard", true, false))
    }

    @Test
    fun signedManifestMetadataIsIsolatedPerFilterProfile() {
        val adguard = FilterListManager.manifestPreferenceKeys("adguard_dns_filter.txt", "adguard")
        val oisd = FilterListManager.manifestPreferenceKeys("adguard_dns_filter.txt", "oisd_big")
        val security = FilterListManager.manifestPreferenceKeys("stevenblack_suspicious_hosts.txt", "security")

        assertEquals("manifest_main_source_version", adguard.first)
        assertEquals("manifest_main_oisd_big_source_version", oisd.first)
        assertNotEquals(adguard, oisd)
        assertEquals("manifest_security_source_version", security.first)
    }

    @Test fun GuardianOwnedSignedFilterHasAnIndependentSourceAndCacheNamespace() {
        val guardian = FilterListManager.manifestPreferenceKeys(
            "guardian_base_filter.txt",
            FilterListManager.GUARDIAN_BASE_SOURCE_ID
        )
        val adguard = FilterListManager.manifestPreferenceKeys("adguard_dns_filter.txt", "adguard")
        val security = FilterListManager.manifestPreferenceKeys("stevenblack_suspicious_hosts.txt", "security")

        assertEquals("guardian_base", FilterListManager.GUARDIAN_BASE_SOURCE_ID)
        assertEquals(10, FilterListManager.MIN_GUARDIAN_BASE_BLOCKS)
        assertEquals("manifest_guardian_base_source_version", guardian.first)
        assertNotEquals(guardian, adguard)
        assertNotEquals(guardian, security)
    }

}
