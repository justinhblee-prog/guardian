package com.guardian.adblock

import android.content.Context
import org.json.JSONObject
import java.lang.reflect.Modifier
import java.net.URL
import java.security.KeyPairGenerator
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseApiClientTest {

    @Test
    fun parsesOnlyTheFlatSignedEntitlementResponseContract() {
        val parsed = parseSignedLicenseTokenResponse(
            JSONObject()
                .put("payload", "tokenVersion=1\\nlicenseExpiresAt=1900000000")
                .put("signature", "c2lnbmF0dXJl")
                .put("expiresIn", 86400)
                .put("licenseStatus", "pro")
        )
        assertEquals("tokenVersion=1\\nlicenseExpiresAt=1900000000", parsed.payload)
        assertEquals("c2lnbmF0dXJl", parsed.signature)
    }

    @Test
    fun rejectsMissingOrNestedSignedEntitlementResponseFieldsAsResponseErrors() {
        val malformed = listOf(
            JSONObject().put("payload", "signed-payload"),
            JSONObject().put("signature", "c2lnbmF0dXJl"),
            JSONObject().put("data", JSONObject().put("payload", "signed-payload").put("signature", "c2lnbmF0dXJl")),
            JSONObject().put("payload", JSONObject.NULL).put("signature", "c2lnbmF0dXJl")
        )
        malformed.forEach { response ->
            try {
                parseSignedLicenseTokenResponse(response)
                throw AssertionError("malformed license response must be rejected")
            } catch (_: LicenseApiResponseException) { }
        }
    }

    @Test
    fun acceptsRsa2048OrStrongerPinnedLicenseKey() {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048)
        val encoded = Base64.getEncoder().encodeToString(generator.generateKeyPair().public.encoded)
        validateLicensePublicKeyConfiguration(encoded)
    }

    @Test
    fun rejectsMissingMalformedAndWeakPinnedLicenseKeys() {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(1024)
        val weakKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().public.encoded)
        listOf("", "not-base64!", weakKey).forEach { encoded ->
            try {
                validateLicensePublicKeyConfiguration(encoded)
                throw AssertionError("invalid pinned license key must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test
    fun invalidVerifierConfigurationIsRecognizedWithoutTreatingItAsTokenCorruption() {
        assertFalse(isLicensePublicKeyConfigurationValid(""))
        assertFalse(isLicensePublicKeyConfigurationValid("not-base64!"))
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(1024)
        val weakKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().public.encoded)
        assertFalse(isLicensePublicKeyConfigurationValid(weakKey))
        generator.initialize(2048)
        val validKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().public.encoded)
        assertTrue(isLicensePublicKeyConfigurationValid(validKey))
    }

    @Test
    fun refreshForbiddenInvalidatesLocalEntitlementButTransientFailuresDoNot() {
        assertTrue(LicenseApiException(403, "device inactive").invalidatesEntitlement)
        assertFalse(LicenseApiException(401, "unauthorized").invalidatesEntitlement)
        assertFalse(LicenseApiException(429, "rate limited").invalidatesEntitlement)
        assertFalse(LicenseApiException(503, "service unavailable").invalidatesEntitlement)
    }

    @Test
    fun statusEndpointRequiresExplicitActiveStatusToRetainProEntitlement() {
        assertTrue(isActiveLicenseStatus("active"))
        assertTrue(isActiveLicenseStatus("ACTIVE"))
        assertFalse(isActiveLicenseStatus("free"))
        assertFalse(isActiveLicenseStatus("inactive"))
        assertFalse(isActiveLicenseStatus(""))
    }

    @Test
    fun entitlementMutationsAndStatusShareOneSynchronizationLock() {
        val client = LicenseApiClient::class.java
        val activate = client.getDeclaredMethod(
            "activate", Context::class.java, String::class.java, String::class.java
        )
        val refresh = client.getDeclaredMethod("refresh", Context::class.java)
        val deactivate = client.getDeclaredMethod("deactivate", Context::class.java)
        val status = client.getDeclaredMethod("status", Context::class.java)
        assertTrue(Modifier.isSynchronized(activate.modifiers))
        assertTrue(Modifier.isSynchronized(refresh.modifiers))
        assertTrue(Modifier.isSynchronized(deactivate.modifiers))
        assertTrue(Modifier.isSynchronized(status.modifiers))
    }

    @Test
    fun exposesSeparateLicenseApplicationSubmissionAndStatusOperations() {
        val client = LicenseApiClient::class.java
        val submit = client.getDeclaredMethod(
            "submitApplication",
            Context::class.java, String::class.java, String::class.java, String::class.java, String::class.java
        )
        val status = client.getDeclaredMethod(
            "applicationStatus", Context::class.java, String::class.java, String::class.java
        )
        assertTrue(Modifier.isPublic(submit.modifiers))
        assertTrue(Modifier.isPublic(status.modifiers))
    }

    @Test
    fun decodesValidUtf8LicenseApiResponse() {
        assertEquals("{\"status\":\"ok\"}", decodeLicenseApiResponseUtf8("{\"status\":\"ok\"}".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun rejectsMalformedUtf8LicenseApiResponse() {
        try {
            decodeLicenseApiResponseUtf8(byteArrayOf(0x7b, 0x22, 0x78, 0x22, 0x3a, 0xc3.toByte(), 0x28, 0x7d))
            throw AssertionError("malformed UTF-8 must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test
    fun acceptsHttpsOriginAndOptionalRootSlash() {
        assertEquals("https://licenses.example.com", parseLicenseApiBaseUrl("https://licenses.example.com/").toString())
        assertEquals("https://licenses.example.com:8443", parseLicenseApiBaseUrl("https://licenses.example.com:8443").toString())
    }

    @Test
    fun rejectsNonHttpsAndCredentialBearingOrigins() {
        listOf(
            "http://licenses.example.com",
            "https://user:pass@licenses.example.com",
            "https://licenses.example.com/path",
            "https://licenses.example.com/path/",
            "https://licenses.example.com///",
            "https://licenses.example.com?tenant=1",
            "https://licenses.example.com#fragment",
            "",
            "   "
        ).forEach { value ->
            try {
                parseLicenseApiBaseUrl(value)
                throw AssertionError("invalid license API origin must be rejected: $value")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test
    fun endpointResolutionUsesRootOriginInsteadOfAppendingToConfiguredPath() {
        val origin = parseLicenseApiBaseUrl("https://licenses.example.com/")
        assertEquals(
            "https://licenses.example.com/v1/licenses/status",
            URL(origin, "/v1/licenses/status").toString()
        )
    }
}
