package com.guardian.adblock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps support lookup credentials on this installation only.
 * The access token is encrypted with an Android Keystore AES-GCM key; the
 * server stores only its SHA-256 hash. No lookup code is shown to the user.
 */
internal object SupportTicketStore {
    private const val PREFS = "guardian_support_private"
    private const val KEY_RECEIPTS = "encrypted_ticket_receipts"
    private const val KEY_ALIAS = "guardian_support_ticket_receipts_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    data class Receipt(val ticketRef: String, val accessToken: String, val subject: String = "")

    internal fun isValidReceipt(ticketRef: String, accessToken: String): Boolean =
        ticketRef.matches(Regex("^GDN-[A-F0-9]{12}$")) &&
            accessToken.matches(Regex("^[A-Za-z0-9_-]{43}$"))

    @Synchronized
    fun save(context: Context, ticketRef: String, accessToken: String, subject: String = "") {
        require(isValidReceipt(ticketRef, accessToken))
        val receipts = read(context).filterNot { it.ticketRef == ticketRef }.toMutableList()
        receipts.add(0, Receipt(ticketRef, accessToken, subject.trim().take(120)))
        require(receipts.size <= 100) { "저장된 문의가 너무 많습니다. 오래된 문의를 정리하세요." }
        write(context, receipts)
    }

    @Synchronized
    fun all(context: Context): List<Receipt> = read(context)

    @Synchronized
    fun updateSubject(context: Context, ticketRef: String, subject: String) {
        val normalized = subject.trim().take(120)
        if (normalized.isBlank()) return
        val receipts = read(context)
        val updated = receipts.map { receipt ->
            if (receipt.ticketRef == ticketRef) receipt.copy(subject = normalized) else receipt
        }
        if (updated != receipts) write(context, updated)
    }

    @Synchronized
    fun remove(context: Context, ticketRef: String) {
        write(context, read(context).filterNot { it.ticketRef == ticketRef })
    }

    private fun read(context: Context): List<Receipt> {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECEIPTS, null) ?: return emptyList()
        return try {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > IV_BYTES + 16)
            val iv = packed.copyOfRange(0, IV_BYTES)
            val ciphertext = packed.copyOfRange(IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            val json = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            val array = JSONArray(json)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val ref = item.optString("ticketRef")
                    val token = item.optString("accessToken")
                    if (isValidReceipt(ref, token)) {
                        add(Receipt(ref, token, item.optString("subject").trim().take(120)))
                    }
                }
            }
        } catch (_: Exception) {
            // A missing/invalidated Keystore key (for example after device restore)
            // must never cause plaintext fallback or expose an unusable receipt.
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_RECEIPTS).apply()
            emptyList()
        }
    }

    private fun write(context: Context, receipts: List<Receipt>) {
        val array = JSONArray()
        receipts.forEach { receipt ->
            array.put(JSONObject()
                .put("ticketRef", receipt.ticketRef)
                .put("accessToken", receipt.accessToken)
                .put("subject", receipt.subject))
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        require(iv.size == IV_BYTES)
        val encrypted = iv + cipher.doFinal(array.toString().toByteArray(StandardCharsets.UTF_8))
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RECEIPTS, encoded).commit()) {
            "문의 조회 정보를 이 기기에 안전하게 저장하지 못했습니다."
        }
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
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
