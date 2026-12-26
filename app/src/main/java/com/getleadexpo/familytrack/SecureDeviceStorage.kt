package com.getleadexpo.familytrack

import android.content.Context
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Encrypts device identifiers and owner consent selections with an AES-GCM key
 * held by Android Keystore. The key itself is never stored in app preferences.
 */
object SecureDeviceStorage {
    private const val PREFS_NAME = "familytrack_secure_device"
    private const val LEGACY_PREFS_NAME = "familytrack_device"
    private const val KEY_ALIAS = "com.getleadexpo.familytrack.device-state.v1"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128
    private const val SET_SEPARATOR = "\u001F"

    private val secureKeys = listOf(
        "owner_user_id",
        "device_id",
        "family_id",
        "consent_categories",
    )

    fun migrateLegacy(context: Context) {
        val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val secure = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        secureKeys.forEach { key ->
            if (!secure.contains(key)) {
                if (key == "consent_categories") {
                    legacy.getStringSet(key, null)?.let { putStringSet(context, key, it) }
                } else {
                    legacy.getString(key, null)?.let { putString(context, key, it) }
                }
            }
            legacy.edit().remove(key).apply()
        }
    }

    fun putString(context: Context, key: String, value: String) {
        val encrypted = encrypt(value.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(key, encrypted).apply()
    }

    fun getString(context: Context, key: String): String? {
        val encrypted = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return null
        return runCatching { decrypt(encrypted).toString(Charsets.UTF_8) }.getOrNull()
    }

    fun putStringSet(context: Context, key: String, values: Set<String>) {
        putString(context, key, values.joinToString(SET_SEPARATOR))
    }

    fun getStringSet(context: Context, key: String): Set<String> {
        val value = getString(context, key) ?: return emptySet()
        if (value.isEmpty()) return emptySet()
        return value.split(SET_SEPARATOR).filter(String::isNotBlank).toSet()
    }

    fun clearPairing(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("owner_user_id")
            .remove("device_id")
            .remove("family_id")
            .remove("consent_categories")
            .apply()
    }

    private fun encrypt(plainText: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val cipherText = cipher.doFinal(plainText)
        val payload = cipher.iv + cipherText
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > IV_LENGTH_BYTES) { "Encrypted device state is invalid." }
        val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
        val cipherText = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        return cipher.doFinal(cipherText)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
