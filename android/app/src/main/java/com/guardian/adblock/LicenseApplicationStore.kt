package com.guardian.adblock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the private application lookup token encrypted at rest on this device. */
internal object LicenseApplicationStore {
    private const val PREFS = "guardian_license_application_v1"
    private const val KEY_RECEIPT = "encrypted_receipt"
    private const val KEY_ALIAS = "guardian_license_application_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    fun save(context: Context, requestRef: String, accessToken: String) {
        require(requestRef.matches(Regex("^[0-9a-fA-F-]{36}$")) && accessToken.length in 32..128)
        val packed = encrypt(JSONObject()
            .put("requestRef", requestRef)
            .put("accessToken", accessToken)
            .toString())
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_RECEIPT, packed).commit()) {
            "라이선스 신청 조회 정보를 안전하게 저장하지 못했습니다."
        }
    }

    @Synchronized
    fun read(context: Context): Pair<String, String>? {
        val packed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECEIPT, null) ?: return null
        val plain = try {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, existingSecretKey(),
                GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        } catch (error: Exception) {
            throw IllegalStateException("저장된 라이선스 신청 조회 정보를 복호화하지 못했습니다.", error)
        }
        val json = JSONObject(plain)
        val requestRef = json.optString("requestRef")
        val accessToken = json.optString("accessToken")
        require(requestRef.matches(Regex("^[0-9a-fA-F-]{36}$")) && accessToken.length in 32..128) {
            "저장된 라이선스 신청 조회 정보가 올바르지 않습니다."
        }
        return requestRef to accessToken
    }

    @Synchronized
    fun clear(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_RECEIPT).commit()

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val packed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun existingSecretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("라이선스 신청 조회용 Keystore 키가 없습니다.")
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .build())
        return generator.generateKey()
    }
}
