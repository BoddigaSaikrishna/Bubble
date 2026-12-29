package com.app.assistant.security

import com.app.assistant.common.RedactingLogger
import com.app.assistant.repository.SettingsRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * Stored owner speaker verification template.
 * Contains ONLY the L2-normalized centroid speaker embedding — never raw voice recordings.
 */
data class StoredVoiceProfile(
    val modelId: String,
    val embeddingDim: Int,
    val centroidEmbedding: FloatArray,
    val sampleCount: Int,
    val enrolledAtMs: Long,
    val intraSampleSimilarityAvg: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StoredVoiceProfile) return false
        return modelId == other.modelId &&
            embeddingDim == other.embeddingDim &&
            centroidEmbedding.contentEquals(other.centroidEmbedding) &&
            sampleCount == other.sampleCount &&
            enrolledAtMs == other.enrolledAtMs &&
            intraSampleSimilarityAvg == other.intraSampleSimilarityAvg
    }

    override fun hashCode(): Int {
        var result = modelId.hashCode()
        result = 31 * result + embeddingDim
        result = 31 * result + centroidEmbedding.contentHashCode()
        result = 31 * result + sampleCount
        result = 31 * result + enrolledAtMs.hashCode()
        result = 31 * result + intraSampleSimilarityAvg.hashCode()
        return result
    }
}

interface VoiceProfileRepository {
    fun hasProfile(): Boolean
    fun saveProfile(profile: StoredVoiceProfile)
    fun loadProfile(): StoredVoiceProfile?
    fun deleteProfile(): Boolean
}

/**
 * Persists the owner speaker embedding template locally inside `filesDir/speaker_profiles/`
 * encrypted via [LocalCipher] (Android Keystore AES-256-GCM in production; zero plaintext fallback).
 */
class EncryptedVoiceProfileStore(
    private val profileDir: File,
    private val cipher: LocalCipher = AndroidKeystoreCipher(),
    private val onEnrollmentStateChanged: ((enrolled: Boolean, timestampMs: Long) -> Unit)? = null
) : VoiceProfileRepository {

    private val profileFile = File(profileDir, PROFILE_FILE_NAME)

    constructor(
        settingsRepository: SettingsRepository,
        cipher: LocalCipher = AndroidKeystoreCipher()
    ) : this(
        profileDir = File(settingsRepository.context.filesDir, PROFILE_DIR_NAME),
        cipher = cipher,
        onEnrollmentStateChanged = { enrolled, ts ->
            settingsRepository.setVoiceProfileEnrolled(enrolled, ts)
        }
    )

    override fun hasProfile(): Boolean = profileFile.exists() && profileFile.length() > HEADER_OVERHEAD_BYTES

    override fun saveProfile(profile: StoredVoiceProfile) {
        require(profile.centroidEmbedding.size == profile.embeddingDim && profile.embeddingDim > 0) {
            "Embedding dimension mismatch."
        }
        if (!profileDir.exists() && !profileDir.mkdirs()) {
            throw IOException("Unable to create encrypted voice profile directory.")
        }

        val normalized = SpeakerEmbeddingUtils.l2Normalize(profile.centroidEmbedding)
        val payload = serialize(profile.copy(centroidEmbedding = normalized))
        val encrypted = cipher.encrypt(payload)

        val tmpFile = File(profileDir, "$PROFILE_FILE_NAME.tmp")
        DataOutputStream(tmpFile.outputStream().buffered()).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(FORMAT_VERSION)
            out.writeInt(encrypted.iv.size)
            out.write(encrypted.iv)
            out.writeInt(encrypted.ciphertext.size)
            out.write(encrypted.ciphertext)
            out.flush()
        }

        val moved = tmpFile.renameTo(profileFile) || (profileFile.delete() && tmpFile.renameTo(profileFile))
        if (!moved) {
            tmpFile.delete()
            throw IOException("Failed to atomically save encrypted voice profile.")
        }

        onEnrollmentStateChanged?.invoke(true, profile.enrolledAtMs)
        RedactingLogger.i(TAG, "Encrypted owner voice profile saved (dim=${profile.embeddingDim}, samples=${profile.sampleCount}).")
    }

    override fun loadProfile(): StoredVoiceProfile? {
        if (!profileFile.exists()) return null
        return try {
            val blob = DataInputStream(profileFile.inputStream().buffered()).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) throw IOException("Invalid voice profile header.")
                val version = input.readInt()
                if (version != FORMAT_VERSION) throw IOException("Unsupported voice profile version: $version")
                val ivLen = input.readInt()
                if (ivLen !in 1..64) throw IOException("Invalid IV length.")
                val iv = ByteArray(ivLen)
                input.readFully(iv)
                val ctLen = input.readInt()
                if (ctLen !in 1..MAX_PAYLOAD_BYTES) throw IOException("Invalid ciphertext length.")
                val ct = ByteArray(ctLen)
                input.readFully(ct)
                EncryptedBlob(iv = iv, ciphertext = ct)
            }
            val plaintext = cipher.decrypt(blob)
            deserialize(plaintext)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to load/decrypt voice profile; failing closed.", e)
            null
        }
    }

    override fun deleteProfile(): Boolean {
        return try {
            if (profileFile.exists()) {
                // Overwrite bytes before deletion as basic local hygiene
                val len = profileFile.length().toInt().coerceAtLeast(0).coerceAtMost(65536)
                if (len > 0) {
                    profileFile.writeBytes(ByteArray(len))
                }
                profileFile.delete()
            }
            val tmp = File(profileDir, "$PROFILE_FILE_NAME.tmp")
            if (tmp.exists()) tmp.delete()
            onEnrollmentStateChanged?.invoke(false, 0L)
            RedactingLogger.i(TAG, "Encrypted owner voice profile deleted.")
            true
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to delete voice profile.", e)
            false
        }
    }

    private fun serialize(profile: StoredVoiceProfile): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(profile.modelId)
            out.writeInt(profile.embeddingDim)
            out.writeInt(profile.sampleCount)
            out.writeLong(profile.enrolledAtMs)
            out.writeFloat(profile.intraSampleSimilarityAvg)
            for (v in profile.centroidEmbedding) {
                out.writeFloat(v)
            }
        }
        return baos.toByteArray()
    }

    private fun deserialize(bytes: ByteArray): StoredVoiceProfile {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val modelId = input.readUTF()
            val dim = input.readInt()
            if (dim !in 1..4096) throw IOException("Invalid embedding dimension: $dim")
            val sampleCount = input.readInt()
            val enrolledAtMs = input.readLong()
            val consistency = input.readFloat()
            val embedding = FloatArray(dim) { input.readFloat() }
            return StoredVoiceProfile(
                modelId = modelId,
                embeddingDim = dim,
                centroidEmbedding = SpeakerEmbeddingUtils.l2Normalize(embedding),
                sampleCount = sampleCount,
                enrolledAtMs = enrolledAtMs,
                intraSampleSimilarityAvg = consistency
            )
        }
    }

    companion object {
        private const val TAG = "EncryptedVoiceProfile"
        const val PROFILE_DIR_NAME = "speaker_profiles"
        const val PROFILE_FILE_NAME = "owner_voice_profile.enc"
        private const val MAGIC = 0x42554234 // "BUB4"
        private const val FORMAT_VERSION = 1
        private const val HEADER_OVERHEAD_BYTES = 16L
        private const val MAX_PAYLOAD_BYTES = 128 * 1024
    }
}
