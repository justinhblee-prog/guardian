package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class FilterDistributionSettingsTest {
    @Test
    fun anyPartialOrCompleteSignedConfigurationRequiresSignedDelivery() {
        assertEquals(false, FilterDistributionSettings.requiresSignedDelivery("", ""))
        assertEquals(true, FilterDistributionSettings.requiresSignedDelivery("https://filters.example.com", ""))
        assertEquals(true, FilterDistributionSettings.requiresSignedDelivery("", "base64-public-key"))
        assertEquals(true, FilterDistributionSettings.requiresSignedDelivery("https://filters.example.com", "base64-public-key"))
    }

    @Test
    fun firstPartySignedFeedDoesNotEnableCommunitySignedDelivery() {
        assertEquals(
            false,
            FilterDistributionSettings.requiresSignedDeliveryForSource(
                guardianOwnedSource = false,
                communityBaseUrl = "",
                communityPublicKey = "",
                guardianBaseUrl = "https://raw.githubusercontent.com/guardian/guardian-filter-data",
                guardianPublicKey = "first-party-key"
            )
        )
        assertEquals(
            true,
            FilterDistributionSettings.requiresSignedDeliveryForSource(
                guardianOwnedSource = true,
                communityBaseUrl = "",
                communityPublicKey = "",
                guardianBaseUrl = "https://raw.githubusercontent.com/guardian/guardian-filter-data",
                guardianPublicKey = "first-party-key"
            )
        )
    }

    @Test
    fun communitySignedFeedDoesNotEnableGuardianOwnedSignedDelivery() {
        assertEquals(
            true,
            FilterDistributionSettings.requiresSignedDeliveryForSource(
                guardianOwnedSource = false,
                communityBaseUrl = "https://filters.example.com",
                communityPublicKey = "community-key",
                guardianBaseUrl = "",
                guardianPublicKey = ""
            )
        )
        assertEquals(
            false,
            FilterDistributionSettings.requiresSignedDeliveryForSource(
                guardianOwnedSource = true,
                communityBaseUrl = "https://filters.example.com",
                communityPublicKey = "community-key",
                guardianBaseUrl = "",
                guardianPublicKey = ""
            )
        )
    }

    @Test
    fun ignoresLegacySavedCommunityOriginWhenSignedCommunityFeedIsDisabled() {
        assertEquals(
            "",
            FilterDistributionSettings.resolveCommunityBaseUrl(
                compiledBaseUrl = "",
                compiledPublicKey = "",
                savedBaseUrl = "https://raw.githubusercontent.com/guardian/guardian-filter-data"
            )
        )
    }

    @Test
    fun retainsSavedCommunityOriginWhenPinnedCommunityKeyIsConfigured() {
        assertEquals(
            "https://filters.example.com",
            FilterDistributionSettings.resolveCommunityBaseUrl(
                compiledBaseUrl = "",
                compiledPublicKey = "pinned-community-key",
                savedBaseUrl = "https://filters.example.com"
            )
        )
    }

    @Test
    fun guardianOwnedServerUsesItsOwnSavedOrCompiledOrigin() {
        assertEquals(
            "https://raw.example.com/guardian-filter-data",
            FilterDistributionSettings.resolveGuardianOwnedBaseUrl(
                "https://raw.example.com/guardian-filter-data/",
                null
            )
        )
        assertEquals(
            "https://mirror.example.com/guardian",
            FilterDistributionSettings.resolveGuardianOwnedBaseUrl(
                "https://raw.example.com/guardian-filter-data",
                "https://mirror.example.com/guardian"
            )
        )
        assertEquals(
            "https://raw.example.com/guardian-filter-data",
            FilterDistributionSettings.resolveGuardianOwnedBaseUrl(
                "https://raw.example.com/guardian-filter-data",
                ""
            )
        )
    }

    @Test
    fun acceptsHttpsOriginAndOptionalPathPrefix() {
        assertEquals(
            "https://filters.example.com",
            FilterDistributionSettings.parseBaseUrl("https://filters.example.com/")
        )
        assertEquals(
            "https://example.com/guardian/filters",
            FilterDistributionSettings.parseBaseUrl("https://example.com/guardian/filters/")
        )
        assertEquals(
            "https://filters.example.com:8443",
            FilterDistributionSettings.parseBaseUrl("https://filters.example.com:8443")
        )
    }

    @Test
    fun rejectsInsecureOrAmbiguousFilterServerAddresses() {
        listOf(
            "",
            "   ",
            "http://filters.example.com",
            "https://user:pass@filters.example.com",
            "https://filters.example.com?tenant=1",
            "https://filters.example.com#fragment",
            "https://filters.example.com:0",
            "https://filters.example.com:65536"
        ).forEach { value ->
            try {
                FilterDistributionSettings.parseBaseUrl(value)
                throw AssertionError("invalid filter server URL must be rejected: $value")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }
    @Test
    fun rejectsServerAddressWhenPinnedSigningKeyIsMissing() {
        try {
            FilterDistributionSettings.validateSignedDeliveryConfiguration(
                "https://filters.example.com",
                ""
            )
            throw AssertionError("signed delivery must not be enabled without a pinned key")
        } catch (error: IllegalArgumentException) {
            assertEquals(
                "현재 앱 빌드에 필터 서명 공개키가 포함되지 않았습니다. 운영 서명 공개키를 포함한 APK가 필요합니다.",
                error.message
            )
        }
    }

    @Test
    fun rejectsMalformedOrWeakPinnedSigningKeys() {
        listOf("not-base64", java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3)))
            .forEach { key ->
                try {
                    FilterDistributionSettings.validateSignedDeliveryConfiguration(
                        "https://filters.example.com",
                        key
                    )
                    throw AssertionError("invalid public key must be rejected")
                } catch (_: IllegalArgumentException) {
                    // expected
                }
            }
    }

}
