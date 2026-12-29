package com.app.assistant.db

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class EncryptionUtilRegressionTest {

    private val testKey: SecretKey = KeyGenerator.getInstance("AES").apply {
        init(256, SecureRandom())
    }.generateKey()

    private val encodeB64: (ByteArray) -> String = { bytes ->
        Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte())).encodeToString(bytes).trim()
    }
    private val decodeB64: (String) -> ByteArray = { text ->
        Base64.getMimeDecoder().decode(text)
    }

    @Test
    fun encryptDecryptString_usesProviderGeneratedUniqueIvsAndRoundTrips() {
        val plaintext = "VOICE_AUTH [VERIFIED_OWNER] score=0.838 threshold=0.65"
        val (ct1, iv1) = AesGcmCipherCore.encryptString(plaintext, testKey, encodeB64)
        val (ct2, iv2) = AesGcmCipherCore.encryptString(plaintext, testKey, encodeB64)

        assertTrue(iv1.isNotBlank())
        assertTrue(iv2.isNotBlank())
        assertNotEquals("Provider-generated GCM IVs must not repeat", iv1, iv2)
        assertNotEquals("Same plaintext must produce distinct ciphertexts", ct1, ct2)
        assertNotEquals(plaintext, ct1)

        assertEquals(plaintext, AesGcmCipherCore.decryptString(ct1, iv1, testKey, decodeB64))
        assertEquals(plaintext, AesGcmCipherCore.decryptString(ct2, iv2, testKey, decodeB64))
    }

    @Test
    fun encryptDecryptBytes_roundTripsWithProviderGeneratedUniqueIvs() {
        val payload = ByteArray(1024) { (it * 31).toByte() }
        val (enc1, iv1) = AesGcmCipherCore.encryptBytes(payload, testKey, encodeB64)
        val (enc2, iv2) = AesGcmCipherCore.encryptBytes(payload, testKey, encodeB64)

        assertNotEquals(iv1, iv2)
        assertArrayEquals(payload, AesGcmCipherCore.decryptBytes(enc1, iv1, testKey, decodeB64))
        assertArrayEquals(payload, AesGcmCipherCore.decryptBytes(enc2, iv2, testKey, decodeB64))
    }

    @Test
    fun emptyInputs_preserveSafeBehavior() {
        val (ct, iv) = AesGcmCipherCore.encryptString("", testKey, encodeB64)
        assertEquals("", ct)
        assertEquals("", iv)
        assertEquals("", AesGcmCipherCore.decryptString("", "", testKey, decodeB64))
        // Legacy plaintext row compatibility when IV is empty
        assertEquals("Legacy plaintext title", AesGcmCipherCore.decryptString("Legacy plaintext title", "", testKey, decodeB64))

        val (encBytes, fileIv) = AesGcmCipherCore.encryptBytes(ByteArray(0), testKey, encodeB64)
        assertEquals(0, encBytes.size)
        assertEquals("", fileIv)
    }

    @Test
    fun tamperedCiphertextAndWrongIv_failClosed() {
        val (ct, iv) = AesGcmCipherCore.encryptString("Sensitive secret", testKey, encodeB64)
        val ctBytes = decodeB64(ct).copyOf()
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        val tamperedCt = encodeB64(ctBytes)

        var stringFailed = false
        try {
            AesGcmCipherCore.decryptString(tamperedCt, iv, testKey, decodeB64)
        } catch (_: Exception) {
            stringFailed = true
        }
        assertTrue("Tampered string ciphertext must fail authentication tag check", stringFailed)

        val (_, otherIv) = AesGcmCipherCore.encryptString("Other", testKey, encodeB64)
        var wrongIvFailed = false
        try {
            AesGcmCipherCore.decryptString(ct, otherIv, testKey, decodeB64)
        } catch (_: Exception) {
            wrongIvFailed = true
        }
        assertTrue("Wrong IV must fail GCM authentication", wrongIvFailed)

        val (encFile, fileIv) = AesGcmCipherCore.encryptBytes("Attachment bytes".toByteArray(), testKey, encodeB64)
        val badFile = encFile.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() }
        var fileFailed = false
        try {
            AesGcmCipherCore.decryptBytes(badFile, fileIv, testKey, decodeB64)
        } catch (_: Exception) {
            fileFailed = true
        }
        assertTrue("Tampered file bytes must throw", fileFailed)

        var emptyFileIvRejected = false
        try {
            AesGcmCipherCore.decryptBytes(encFile, "", testKey, decodeB64)
        } catch (_: SecurityException) {
            emptyFileIvRejected = true
        }
        assertTrue("Missing file IV must throw SecurityException", emptyFileIvRejected)
    }

    @Test
    fun legacyCallerProvidedIvAndWrappedBase64_remainsDecryptable() {
        // Simulate pre-fix row written with a caller-supplied 12-byte IV and wrapped Base64.DEFAULT
        val legacyPlaintext = "Older conversation title and memory entry — preserved across update!"
        val legacyIv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val legacyCipher = Cipher.getInstance("AES/GCM/NoPadding")
        legacyCipher.init(Cipher.ENCRYPT_MODE, testKey, GCMParameterSpec(128, legacyIv))
        val legacyCt = legacyCipher.doFinal(legacyPlaintext.toByteArray(Charsets.UTF_8))

        val wrappedCt = encodeB64(legacyCt)
        val wrappedIv = encodeB64(legacyIv)
        assertEquals(legacyPlaintext, AesGcmCipherCore.decryptString(wrappedCt, wrappedIv, testKey, decodeB64))
    }
}
