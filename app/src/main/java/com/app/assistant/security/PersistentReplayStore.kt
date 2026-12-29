package com.app.assistant.security

import com.app.assistant.common.RedactingLogger
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * Privacy-preserving encrypted persistent replay entry.
 * Stores ONLY salted/raw SHA-256 waveform digest + L2-normalized embedding + timestamp (TTL-expiring).
 * Never stores raw audio.
 */
data class ReplayCacheEntry(
    val waveformHash: String,
    val embedding: FloatArray,
    val recordedAtMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReplayCacheEntry) return false
        return waveformHash == other.waveformHash &&
            embedding.contentEquals(other.embedding) &&
            recordedAtMs == other.recordedAtMs
    }

    override fun hashCode(): Int {
        var result = waveformHash.hashCode()
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + recordedAtMs.hashCode()
        return result
    }
}

interface ReplayHistoryRepository {
    fun loadRecent(nowMs: Long): List<ReplayCacheEntry>
    fun record(entry: ReplayCacheEntry, nowMs: Long)
    fun clear(): Boolean
}

/**
 * Android Keystore AES-256-GCM encrypted persistent replay cache surviving app restarts.
 * Enforces a bounded ring size ([maxEntries]) and automatic TTL pruning ([ttlMs]).
 */
class EncryptedReplayHistoryStore(
    private val storeDir: File,
    private val cipher: LocalCipher = AndroidKeystoreCipher(REPLAY_KEY_ALIAS),
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS
) : ReplayHistoryRepository {

    private val cacheFile = File(storeDir, CACHE_FILE_NAME)

    @Synchronized
    override fun loadRecent(nowMs: Long): List<ReplayCacheEntry> {
        if (!cacheFile.exists()) return emptyList()
        return try {
            val blob = DataInputStream(cacheFile.inputStream().buffered()).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) throw IOException("Invalid replay cache magic.")
                val version = input.readInt()
                if (version != FORMAT_VERSION) throw IOException("Unsupported replay cache version.")
                val ivLen = input.readInt()
                if (ivLen !in 1..64) throw IOException("Invalid IV length.")
                val iv = ByteArray(ivLen).also { input.readFully(it) }
                val ctLen = input.readInt()
                if (ctLen !in 1..MAX_PAYLOAD_BYTES) throw IOException("Invalid ciphertext length.")
                val ct = ByteArray(ctLen).also { input.readFully(it) }
                EncryptedBlob(iv, ct)
            }
            val plaintext = cipher.decrypt(blob)
            deserialize(plaintext).filter { nowMs - it.recordedAtMs in 0..ttlMs }.take(maxEntries)
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Replay cache load failed; clearing stale/corrupt cache safely.", e)
            emptyList()
        }
    }

    @Synchronized
    override fun record(entry: ReplayCacheEntry, nowMs: Long) {
        try {
            if (!storeDir.exists() && !storeDir.mkdirs()) return
            val existing = loadRecent(nowMs).toMutableList()
            existing.removeAll { it.waveformHash == entry.waveformHash }
            existing.add(0, entry)
            val pruned = existing.take(maxEntries)

            val plaintext = serialize(pruned)
            val encrypted = cipher.encrypt(plaintext)
            val tmpFile = File(storeDir, "$CACHE_FILE_NAME.tmp")
            DataOutputStream(tmpFile.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeInt(encrypted.iv.size)
                out.write(encrypted.iv)
                out.writeInt(encrypted.ciphertext.size)
                out.write(encrypted.ciphertext)
                out.flush()
            }
            val moved = tmpFile.renameTo(cacheFile) || (cacheFile.delete() && tmpFile.renameTo(cacheFile))
            if (!moved) tmpFile.delete()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to persist encrypted replay cache entry.", e)
        }
    }

    @Synchronized
    override fun clear(): Boolean {
        return try {
            if (cacheFile.exists()) {
                val len = cacheFile.length().toInt().coerceIn(0, 65536)
                if (len > 0) cacheFile.writeBytes(ByteArray(len))
                cacheFile.delete()
            }
            val tmp = File(storeDir, "$CACHE_FILE_NAME.tmp")
            if (tmp.exists()) tmp.delete()
            true
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to wipe replay cache.", e)
            false
        }
    }

    private fun serialize(entries: List<ReplayCacheEntry>): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeInt(entries.size)
            for (e in entries) {
                out.writeUTF(e.waveformHash)
                out.writeLong(e.recordedAtMs)
                out.writeInt(e.embedding.size)
                for (v in e.embedding) out.writeFloat(v)
            }
        }
        return baos.toByteArray()
    }

    private fun deserialize(bytes: ByteArray): List<ReplayCacheEntry> {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val count = input.readInt()
            if (count !in 0..256) throw IOException("Invalid replay entry count.")
            return (0 until count).map {
                val hash = input.readUTF()
                val ts = input.readLong()
                val dim = input.readInt()
                if (dim !in 1..4096) throw IOException("Invalid replay embedding dim.")
                val emb = FloatArray(dim) { input.readFloat() }
                ReplayCacheEntry(hash, emb, ts)
            }
        }
    }

    companion object {
        private const val TAG = "EncryptedReplayStore"
        const val CACHE_FILE_NAME = "replay_cache.enc"
        const val REPLAY_KEY_ALIAS = "com.app.assistant.replay_cache_key"
        private const val MAGIC = 0x42555231 // "BUR1"
        private const val FORMAT_VERSION = 1
        private const val MAX_PAYLOAD_BYTES = 512 * 1024
        const val DEFAULT_MAX_ENTRIES = 32
        const val DEFAULT_TTL_MS = 24L * 60L * 60L * 1000L // 24 hours
    }
}
