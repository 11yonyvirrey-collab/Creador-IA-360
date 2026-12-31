package com.creadoria360.app

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Stores the backend access token encrypted with a non-exportable Android Keystore key.
 * The encrypted preferences file is intentionally excluded from Android device/cloud backups.
 */
internal object BackendTokenStore {
    private const val SECURE_PREFS_NAME = "creador_ia_360_secure"
    private const val ENCRYPTED_TOKEN_KEY = "backend_token_aes_gcm_v1"
    private const val LEGACY_TOKEN_KEY = "gemini_backend_token"
    private const val KEY_ALIAS = "creador_ia_360_backend_token_aes_v1"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    /**
     * Reads the encrypted value, or migrates the legacy plaintext value.
     * The legacy entry is removed only after encryption and a decrypt/read-back check succeed.
     */
    fun getOrMigrate(context: Context, legacyPrefs: SharedPreferences): String {
        val securePrefs = context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
        val encrypted = securePrefs.getString(ENCRYPTED_TOKEN_KEY, null)
        if (!encrypted.isNullOrBlank()) {
            val value = decrypt(encrypted)
            removeLegacyAfterVerification(legacyPrefs)
            return value
        }

        val legacyValue = legacyPrefs.getString(LEGACY_TOKEN_KEY, null) ?: return ""
        val encoded = encrypt(legacyValue)
        check(securePrefs.edit().putString(ENCRYPTED_TOKEN_KEY, encoded).commit()) {
            "No se pudo guardar el token cifrado."
        }
        val verified = decrypt(securePrefs.getString(ENCRYPTED_TOKEN_KEY, null)
            ?: error("No se encontró el token cifrado después de guardarlo."))
        check(verified == legacyValue) { "La verificación del token cifrado no coincidió." }
        removeLegacyAfterVerification(legacyPrefs)
        return verified
    }

    /** Encrypts and verifies the new value before removing any legacy plaintext copy. */
    fun save(context: Context, legacyPrefs: SharedPreferences, token: String) {
        val securePrefs = context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
        val encoded = encrypt(token)
        check(securePrefs.edit().putString(ENCRYPTED_TOKEN_KEY, encoded).commit()) {
            "No se pudo escribir el almacenamiento cifrado."
        }
        val verified = decrypt(securePrefs.getString(ENCRYPTED_TOKEN_KEY, null)
            ?: error("No se encontró el token cifrado después de guardarlo."))
        check(verified == token) { "La verificación del token cifrado no coincidió." }
        removeLegacyAfterVerification(legacyPrefs)
    }

    private fun removeLegacyAfterVerification(legacyPrefs: SharedPreferences) {
        if (legacyPrefs.contains(LEGACY_TOKEN_KEY)) {
            check(legacyPrefs.edit().remove(LEGACY_TOKEN_KEY).commit()) {
                "El token ya está cifrado, pero no se pudo retirar la copia antigua."
            }
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        val payload = cipher.iv + encrypted
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > IV_LENGTH_BYTES) { "El token cifrado está incompleto." }
        val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
        val ciphertext = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
