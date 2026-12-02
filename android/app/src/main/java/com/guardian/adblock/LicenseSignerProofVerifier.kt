package com.guardian.adblock

import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Verifies a short-lived proof produced by the live license API's configured RSA signer. */
internal object LicenseSignerProofVerifier {
    private val NONCE = Regex("[A-Za-z0-9_-]{43}")
    private const val CLOCK_SKEW_SECONDS = 300L

    fun verify(
        payload: String,
        signatureBase64: String,
        publicKeyX509Base64: String,
        nowEpochSeconds: Long
    ) {
        val lines = payload.split('\n')
        require(lines.size == 3 && lines[0] == "guardian-license-signer-proof-v1") {
            "라이선스 서버 서명 증명 형식이 올바르지 않습니다."
        }
        require(lines[1].startsWith("issuedAt=") && lines[2].startsWith("nonce=")) {
            "라이선스 서버 서명 증명 항목이 올바르지 않습니다."
        }
        val issuedAt = lines[1].removePrefix("issuedAt=").toLongOrNull()
            ?: throw IllegalArgumentException("라이선스 서버 서명 증명 발급 시각이 올바르지 않습니다.")
        val nonce = lines[2].removePrefix("nonce=")
        require(issuedAt > 0L && issuedAt <= nowEpochSeconds + CLOCK_SKEW_SECONDS &&
            nowEpochSeconds - issuedAt <= CLOCK_SKEW_SECONDS) {
            "라이선스 서버 서명 증명이 만료되었거나 발급 시각이 올바르지 않습니다."
        }
        require(NONCE.matches(nonce)) {
            "라이선스 서버 서명 증명 난수 값이 올바르지 않습니다."
        }
        val publicKeyBytes = try {
            Base64.getDecoder().decode(publicKeyX509Base64)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("앱의 라이선스 검증 공개키 인코딩이 올바르지 않습니다.", error)
        }
        val signatureBytes = try {
            Base64.getDecoder().decode(signatureBase64)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("라이선스 서버 서명 증명 인코딩이 올바르지 않습니다.", error)
        }
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(publicKeyBytes)) as? RSAPublicKey
            ?: throw IllegalArgumentException("앱의 라이선스 검증 공개키 형식이 올바르지 않습니다.")
        require(publicKey.modulus.bitLength() >= 2048) {
            "앱의 라이선스 검증 공개키가 너무 짧습니다."
        }
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update(payload.toByteArray(Charsets.UTF_8))
        if (!verifier.verify(signatureBytes)) {
            throw LicenseTokenVerificationException(
                "LICENSE_TOKEN_SIGNATURE_INVALID",
                IllegalArgumentException("라이선스 서버 서명 검증 실패: 서버 서명 키와 앱 공개키가 일치하지 않습니다.")
            )
        }
    }
}
