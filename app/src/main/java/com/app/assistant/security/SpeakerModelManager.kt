package com.app.assistant.security

import android.content.Context
import com.app.assistant.common.RedactingLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages on-demand download, SHA-256 integrity validation, storage, and deletion of the
 * official Sherpa-ONNX 3D-Speaker CAM++ English VoxCeleb 16 kHz speaker embedding model.
 *
 * Security rule: speaker verification remains NOT_CONFIGURED (fail-closed) until this
 * model is downloaded and passes exact size + SHA-256 validation.
 */
class SpeakerModelManager(private val context: Context) {

    private val modelDir = File(context.filesDir, MODEL_DIR_NAME)
    private val modelFile = File(modelDir, MODEL_FILE_NAME)
    private val markerFile = File(modelDir, MARKER_FILE_NAME)

    private var currentCall: Call? = null
    private val isCancelled = AtomicBoolean(false)

    fun getModelId(): String = MODEL_ID
    fun getModelPath(): String = modelFile.absolutePath

    /**
     * Fast check whether the speaker model file exists with the exact expected byte size.
     * Call [validateInstalledModel] before initializing native inference or on manual verify.
     */
    fun isModelDownloaded(): Boolean {
        return modelDir.exists() &&
            markerFile.exists() &&
            modelFile.exists() &&
            modelFile.length() == EXPECTED_SIZE_BYTES
    }

    /**
     * Computes SHA-256 of the installed speaker model and verifies it against the official
     * k2-fsa/sherpa-onnx GitHub release digest.
     */
    fun validateInstalledModel(): Boolean {
        if (!modelFile.exists() || modelFile.length() != EXPECTED_SIZE_BYTES) {
            RedactingLogger.w(TAG, "Speaker model missing or unexpected byte size.")
            return false
        }
        val actualSha = computeSha256(modelFile)
        val matches = actualSha.equals(EXPECTED_SHA256, ignoreCase = true)
        if (!matches) {
            RedactingLogger.e(TAG, "Speaker model SHA-256 mismatch.")
        }
        return matches
    }

    suspend fun downloadModel(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        isCancelled.set(false)
        withContext(Dispatchers.IO) {
            val tmpFile = File(modelDir, "$MODEL_FILE_NAME.tmp")
            try {
                if (!modelDir.exists() && !modelDir.mkdirs()) {
                    throw IOException("Unable to create speaker model directory.")
                }

                if (modelFile.exists() &&
                    modelFile.length() == EXPECTED_SIZE_BYTES &&
                    computeSha256(modelFile).equals(EXPECTED_SHA256, ignoreCase = true)
                ) {
                    markerFile.writeText("model=$MODEL_ID\nverifiedAt=${System.currentTimeMillis()}\n")
                    onProgress(EXPECTED_SIZE_BYTES, EXPECTED_SIZE_BYTES)
                    onComplete(true, null)
                    return@withContext
                }

                if (tmpFile.exists()) tmpFile.delete()
                if (isCancelled.get()) throw IOException("Download cancelled by user.")

                val request = Request.Builder().url(OFFICIAL_MODEL_URL).build()
                val call = client.newCall(request)
                currentCall = call

                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} downloading speaker verification model.")
                    }
                    val body = response.body ?: throw IOException("Empty response body for speaker model.")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                if (isCancelled.get()) {
                                    throw IOException("Download cancelled by user.")
                                }
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                onProgress(downloaded, EXPECTED_SIZE_BYTES)
                            }
                            output.flush()
                        }
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (tmpFile.length() != EXPECTED_SIZE_BYTES ||
                        !actualSha.equals(EXPECTED_SHA256, ignoreCase = true)
                    ) {
                        tmpFile.delete()
                        throw IOException("Speaker model integrity check failed (SHA-256 mismatch).")
                    }
                }

                val moved = tmpFile.renameTo(modelFile) || (modelFile.delete() && tmpFile.renameTo(modelFile))
                if (!moved) {
                    tmpFile.delete()
                    throw IOException("Failed to save speaker verification model.")
                }

                markerFile.writeText("model=$MODEL_ID\ninstalledAt=${System.currentTimeMillis()}\n")
                currentCall = null
                onProgress(EXPECTED_SIZE_BYTES, EXPECTED_SIZE_BYTES)
                onComplete(true, null)
            } catch (e: Exception) {
                currentCall = null
                if (tmpFile.exists()) tmpFile.delete()
                RedactingLogger.e(TAG, "Speaker model download failed", e)
                val msg = if (isCancelled.get()) "Download cancelled." else e.message ?: "Download failed."
                onComplete(false, msg)
            }
        }
    }

    fun cancelDownload() {
        isCancelled.set(true)
        currentCall?.cancel()
        currentCall = null
    }

    fun deleteLocalModel(): Boolean {
        cancelDownload()
        if (!modelDir.exists()) return true
        return try {
            modelDir.deleteRecursively()
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to delete speaker model directory", e)
            false
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "SpeakerModelManager"
        private const val MODEL_DIR_NAME = "speaker_models"
        private const val MARKER_FILE_NAME = ".installed"

        const val MODEL_ID = "3dspeaker_campplus_sv_en_voxceleb_16k"
        const val MODEL_FILE_NAME = "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
        const val MODEL_DISPLAY_NAME = "3D-Speaker CAM++ English VoxCeleb 16 kHz"
        const val OFFICIAL_MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$MODEL_FILE_NAME"
        const val EXPECTED_SIZE_BYTES = 29_596_979L
        const val EXPECTED_SHA256 =
            "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"
    }
}
