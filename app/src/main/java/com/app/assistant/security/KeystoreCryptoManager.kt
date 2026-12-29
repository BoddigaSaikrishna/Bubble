package com.app.assistant.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted binary payload produced by [LocalCipher].
 */
data class EncryptedBlob(
    val iv: ByteArray,
    val ciphertext: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedBlob) return false
        return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int = 31 * iv.contentHashCode() + ciphertext.contentHashCode()
}

/**
 * Abstraction over local authenticated encryption so storage classes can be unit-tested
 * without mocking Android Keystore internals.
 */
interface LocalCipher {
    fun encrypt(plaintext: ByteArray): EncryptedBlob
    fun decrypt(blob: EncryptedBlob): ByteArray
}

class KeystoreUnavailableException(
    message: String,
    cause: Throwable? = null
) : SecurityException(message, cause)

/**
 * Strict Android Keystore AES-256-GCM cipher used for sensitive local security artifacts
 * such as owner speaker embedding templates.
 *
 * Security guarantee: NO plaintext fallback and NO ephemeral in-memory key fallback.
 * If Android Keystore is unavailable or tampered with, operations fail closed.
 */
class AndroidKeystoreCipher(
    private val keyAlias: String = VOICE_PROFILE_KEY_ALIAS
) : LocalCipher {

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            if (keyStore.containsAlias(keyAlias)) {
                val entry = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
                if (entry != null) {
                    return entry.secretKey
                }
            }
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEY_STORE
            )
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        } catch (e: Exception) {
            throw KeystoreUnavailableException(
                "Android Keystore key '$keyAlias' is unavailable; refusing insecure fallback.",
                e
            )
        }
    }

    override fun encrypt(plaintext: ByteArray): EncryptedBlob {
        if (plaintext.isEmpty()) {
            throw IllegalArgumentException("Refusing to encrypt empty payload.")
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
                ?: throw KeystoreUnavailableException("Cipher failed to generate a random GCM IV.")
            val ciphertext = cipher.doFinal(plaintext)
            EncryptedBlob(iv = iv, ciphertext = ciphertext)
        } catch (e: KeystoreUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw KeystoreUnavailableException("Failed to encrypt sensitive data via Android Keystore.", e)
        }
    }

    override fun decrypt(blob: EncryptedBlob): ByteArray {
        if (blob.iv.size != GCM_IV_LENGTH_BYTES || blob.ciphertext.isEmpty()) {
            throw KeystoreUnavailableException("Malformed encrypted payload (invalid IV or ciphertext).")
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            cipher.doFinal(blob.ciphertext)
        } catch (e: KeystoreUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw KeystoreUnavailableException(
                "Failed to decrypt sensitive data; profile may be corrupted or key invalidated.",
                e
            )
        }
    }

    companion object {
        const val VOICE_PROFILE_KEY_ALIAS = "com.app.assistant.voice_profile_key"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}
