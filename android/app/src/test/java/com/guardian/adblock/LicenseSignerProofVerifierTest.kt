package com.guardian.adblock

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class LicenseSignerProofVerifierTest {
    private val now = 1_800_000_000L

    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun payload(issuedAt: Long = now): String =
        listOf(
            "guardian-license-signer-proof-v1",
            "issuedAt=$issuedAt",
            "nonce=" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
        ).joinToString("\n")

    private fun signature(payload: String, pair: KeyPair): String {
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(pair.private)
        signer.update(payload.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    private fun publicKey(pair: KeyPair): String =
        Base64.getEncoder().encodeToString(pair.public.encoded)

    @Test fun acceptsFreshProofSignedByPinnedServerKey() {
        val pair = keyPair()
        LicenseSignerProofVerifier.verify(payload(), signature(payload(), pair), publicKey(pair), now)
        assertTrue(true)
    }

    @Test fun rejectsProofSignedByDifferentServerKey() {
        val expected = keyPair()
        val other = keyPair()
        assertThrows(IllegalArgumentException::class.java) {
            LicenseSignerProofVerifier.verify(payload(), signature(payload(), other), publicKey(expected), now)
        }
    }

    @Test fun rejectsModifiedProofAndExpiredProof() {
        val pair = keyPair()
        val valid = payload()
        val signed = signature(valid, pair)
        assertThrows(IllegalArgumentException::class.java) {
            LicenseSignerProofVerifier.verify(valid.replace("issuedAt=", "issuedAt=1"), signed, publicKey(pair), now)
        }
        val expired = payload(now - 301)
        assertThrows(IllegalArgumentException::class.java) {
            LicenseSignerProofVerifier.verify(expired, signature(expired, pair), publicKey(pair), now)
        }
    }

    @Test fun rejectsMalformedNonceAndPayload() {
        val pair = keyPair()
        val malformed = "guardian-license-signer-proof-v1\nissuedAt=$now\nnonce=short"
        assertThrows(IllegalArgumentException::class.java) {
            LicenseSignerProofVerifier.verify(malformed, signature(malformed, pair), publicKey(pair), now)
        }
    }
}
