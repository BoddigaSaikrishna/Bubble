package com.app.assistant.db

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.app.assistant.common.RedactingLogger
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM AES-256-GCM core shared by [EncryptionUtil] and JVM regression tests.
 *
 * Security invariant:
 * - Encryption ALWAYS calls `cipher.init(Cipher.ENCRYPT_MODE, secretKey)` with NO caller-supplied
 *   IV so Android Keystore (`setRandomizedEncryptionRequired(true)`) generates a fresh nonce
 *   and exposes it via `cipher.iv`.
 * - Decryption restores the persisted IV via [GCMParameterSpec] (128-bit authentication tag).
 */
internal object AesGcmCipherCore {
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val TAG_LENGTH_BIT = 128
    const val FALLBACK_UNAVAILABLE = "[Encrypted content unavailable]"

    fun encryptString(
        input: String,
        secretKey: SecretKey,
        encodeBase64: (ByteArray) -> String
    ): Pair<String, String> {
        if (input.isEmpty()) return Pair("", "")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val generatedIv = cipher.iv
        require(generatedIv != null && generatedIv.size in 12..16) {
            "Cipher provider did not generate a valid GCM IV."
        }
        val encryptedBytes = cipher.doFinal(input.toByteArray(Charsets.UTF_8))
        return Pair(encodeBase64(encryptedBytes), encodeBase64(generatedIv))
    }

    fun decryptString(
        encryptedInput: String,
        ivString: String,
        secretKey: SecretKey,
        decodeBase64: (String) -> ByteArray
    ): String {
        if (encryptedInput.isEmpty() || ivString.isEmpty()) return encryptedInput
        val iv = decodeBase64(ivString)
        require(iv.size in 12..16) { "Stored GCM IV length is invalid." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BIT, iv))
        val encryptedBytes = decodeBase64(encryptedInput)
        val decryptedBytes = cipher.doFinal(encryptedBytes)
        return String(decryptedBytes, Charsets.UTF_8)
    }

    fun encryptBytes(
        inputBytes: ByteArray,
        secretKey: SecretKey,
        encodeBase64: (ByteArray) -> String
    ): Pair<ByteArray, String> {
        if (inputBytes.isEmpty()) return Pair(ByteArray(0), "")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val generatedIv = cipher.iv
        require(generatedIv != null && generatedIv.size in 12..16) {
            "Cipher provider did not generate a valid GCM IV."
        }
        val encryptedBytes = cipher.doFinal(inputBytes)
        return Pair(encryptedBytes, encodeBase64(generatedIv))
    }

    fun decryptBytes(
        encryptedBytes: ByteArray,
        ivString: String,
        secretKey: SecretKey,
        decodeBase64: (String) -> ByteArray
    ): ByteArray {
        if (encryptedBytes.isEmpty() || ivString.isEmpty()) {
            throw SecurityException("Cannot decrypt empty payload or missing IV.")
        }
        val iv = decodeBase64(ivString)
        if (iv.size !in 12..16) {
            throw SecurityException("Stored GCM IV length is invalid.")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BIT, iv))
        return cipher.doFinal(encryptedBytes)
    }
}

object EncryptionUtil {
    private const val TAG = "EncryptionUtil"
    private const val KEY_SIZE = 256
    private const val KEY_ALIAS = "com.app.assistant.database_key"
    private const val ANDROID_KEY_STORE = "AndroidKeyStore"

    private val encodeB64: (ByteArray) -> String = { bytes ->
        Base64.encodeToString(bytes, Base64.DEFAULT).trim()
    }
    private val decodeB64: (String) -> ByteArray = { encoded ->
        Base64.decode(encoded, Base64.DEFAULT)
    }

    // Retrieve or generate a persistent AES-256-GCM key in Android Keystore
    private val secretKey: SecretKey by lazy {
        getOrCreateSecretKey()
    }

    /**
     * Encrypts a string using Android Keystore with a provider-generated GCM IV.
     * Returns `(ciphertextBase64, generatedIvBase64)`. Fails closed; never stores plaintext.
     */
    fun encrypt(input: String): Pair<String, String> {
        if (input.isEmpty()) return Pair("", "")
        return try {
            AesGcmCipherCore.encryptString(input, secretKey, encodeB64)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Encryption failed; refusing plaintext fallback", e)
            throw SecurityException("Local encryption failed; refusing to store plaintext.", e)
        }
    }

    /**
     * Decrypts a previously encrypted string using its stored IV.
     * Compatible with both provider-generated IVs and legacy rows encrypted with a valid 12-byte IV.
     */
    fun decrypt(
        encryptedInput: String,
        ivString: String,
    ): String {
        if (encryptedInput.isEmpty() || ivString.isEmpty()) return encryptedInput
        return try {
            AesGcmCipherCore.decryptString(encryptedInput, ivString, secretKey, decodeB64)
        } catch (e: Exception) {
            RedactingLogger.w(TAG, "Decryption failed for stored entry", e)
            AesGcmCipherCore.FALLBACK_UNAVAILABLE
        }
    }

    /**
     * Encrypts raw file bytes using Android Keystore with a provider-generated GCM IV.
     * Returns `(ciphertextBytes, generatedIvBase64)`. Fails closed; never writes plaintext.
     */
    fun encryptFile(inputBytes: ByteArray): Pair<ByteArray, String> {
        if (inputBytes.isEmpty()) return Pair(ByteArray(0), "")
        return try {
            AesGcmCipherCore.encryptBytes(inputBytes, secretKey, encodeB64)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "File encryption failed; refusing plaintext fallback", e)
            throw SecurityException("Local file encryption failed; refusing to write plaintext.", e)
        }
    }

    /**
     * Decrypts a file byte array using its stored IV (fails closed on corrupted/invalid ciphertext).
     */
    fun decryptFile(encryptedBytes: ByteArray, ivString: String): ByteArray {
        return try {
            AesGcmCipherCore.decryptBytes(encryptedBytes, ivString, secretKey, decodeB64)
        } catch (e: SecurityException) {
            RedactingLogger.e(TAG, "File decryption rejected", e)
            throw e
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "File decryption failed", e)
            throw SecurityException("Failed to decrypt local attachment.", e)
        }
    }

    // Retrieve or create a persistent AES-256-GCM key in Android KeyStore (no insecure fallback)
    private fun getOrCreateSecretKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                if (entry != null) {
                    return entry.secretKey
                }
            }

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEY_STORE
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Android Keystore unavailable; refusing insecure fallback key", e)
            throw SecurityException("Android Keystore unavailable; cannot initialize encryption key.", e)
        }
    }
}
