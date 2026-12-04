package com.guardian.adblock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the administrator session credential with a non-exportable Android Keystore key. */
internal object GuardianAdminSessionStore {
    private const val PREFS = "guardian_admin_session_v1"
    private const val KEY_TOKEN = "encrypted_admin_token"
    private const val KEY_AUTH_COOKIE = "encrypted_auth_cookie"
    private const val KEY_ALIAS = "guardian_admin_session_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    fun save(context: Context, token: String) {
        require(token.length >= 32 && token.length <= 512) { "관리자 인증 정보를 확인하세요." }
        val encryptedToken = encrypt(token)
        persist(context) { putString(KEY_TOKEN, encryptedToken) }
        AdminChannelAuthClient.clearLegacy(context)
    }

    /**
     * Encrypt both credentials before touching preferences, then commit them together.
     * A failed cookie write can therefore never leave a newly-written token paired with
     * an old or missing cookie.
     */
    @Synchronized
    fun saveNeonSession(context: Context, accessToken: String, cookie: String) {
        require(accessToken.length in 32..16_384 && cookie.length in 1..8_192)
        val encryptedToken = encrypt(accessToken)
        val encryptedCookie = encrypt(cookie)
        persist(context) {
            putString(KEY_TOKEN, encryptedToken)
            putString(KEY_AUTH_COOKIE, encryptedCookie)
        }
    }

    @Synchronized
    fun readNeonCookie(context: Context): String? = readEncrypted(context, KEY_AUTH_COOKIE)

    @Synchronized
    fun updateNeonAccessToken(context: Context, accessToken: String) {
        require(accessToken.length in 32..16_384)
        val encryptedToken = encrypt(accessToken)
        persist(context) { putString(KEY_TOKEN, encryptedToken) }
    }

    private fun encrypt(value: String): String {
        val packed = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        } catch (error: Exception) {
            throw GuardianAdminSessionStorageException("keystore_encryption", error)
        }
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun persist(context: Context, write: android.content.SharedPreferences.Editor.() -> Unit) {
        val editor = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply(write)
        } catch (error: Exception) {
            throw GuardianAdminSessionStorageException("preferences_prepare", error)
        }
        val committed = try {
            editor.commit()
        } catch (error: Exception) {
            throw GuardianAdminSessionStorageException("preferences_commit", error)
        }
        if (!committed) {
            throw GuardianAdminSessionStorageException("preferences_commit")
        }
    }

    private fun readEncrypted(context: Context, key: String): String? {
        val packed = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
        } catch (error: Exception) {
            throw GuardianAdminSessionStorageException("preferences_read", error)
        } ?: return null
        return try {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                existingSecretKey(),
                GCMParameterSpec(128, bytes.copyOfRange(0, 12))
            )
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        } catch (error: GuardianAdminSessionStorageException) {
            throw error
        } catch (error: Exception) {
            // Never delete encrypted credentials on a read/decryption failure.
            // Preserve the ciphertext for diagnosis or recovery after an app update.
            throw GuardianAdminSessionStorageException("keystore_decryption", error)
        }
    }

    @Synchronized
    fun read(context: Context): String? = readEncrypted(context, KEY_TOKEN)

    @Synchronized
    fun clear(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_TOKEN).remove(KEY_AUTH_COOKIE).commit()

    @Synchronized
    fun clearAll(context: Context): Boolean {
        val cleared = clear(context)
        AdminChannelAuthClient.clearLegacy(context)
        return cleared
    }

    private fun existingSecretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw GuardianAdminSessionStorageException("keystore_key_missing")
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(false)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
