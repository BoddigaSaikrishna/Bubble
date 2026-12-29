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
 * Manages on-demand download and SHA-256 integrity validation of the MIT-licensed
 * AASIST ASVspoof2019-LA ONNX anti-spoofing model (`SpeechAntiSpoofingBenchmarks/AASIST`).
 *
 * Documented limitations (straight from official benchmark README):
 * - License: MIT (`clovaai/aasist` / `SpeechAntiSpoofingBenchmarks/AASIST`).
 * - EER: 0.83% (ASVspoof2019 LA), 12.35% (ASVspoof2021 LA), 17.04% (ASVspoof2021 DF),
 *   43.01% (InTheWild). Strong against classic LA TTS/VC spoofs, NOT infallible on modern
 *   in-the-wild deepfakes or loudspeaker replays.
 * - Runtime note: `sherpa-onnx-1.13.2.aar` bundles its own `libonnxruntime.so` without Java
 *   `ai.onnxruntime.*` APIs. Adding a mismatched `onnxruntime-android` Maven artifact causes
 *   native symbol conflicts (`OrtGetApiBase`). See [RuntimeAasistPadEngine] for fail-closed handling.
 */
class AasistPadModelManager(private val context: Context) {

    private val modelDir = File(context.filesDir, MODEL_DIR_NAME)
    private val modelFile = File(modelDir, MODEL_FILE_NAME)
    private val markerFile = File(modelDir, MARKER_FILE_NAME)

    private var currentCall: Call? = null
    private val isCancelled = AtomicBoolean(false)

    fun getModelPath(): String = modelFile.absolutePath

    fun isModelDownloaded(): Boolean =
        modelDir.exists() &&
            markerFile.exists() &&
            modelFile.exists() &&
            modelFile.length() == EXPECTED_SIZE_BYTES

    fun validateInstalledModel(): Boolean {
        if (!modelFile.exists() || modelFile.length() != EXPECTED_SIZE_BYTES) {
            return false
        }
        val actualSha = computeSha256(modelFile)
        val ok = actualSha.equals(EXPECTED_SHA256, ignoreCase = true)
        if (!ok) {
            RedactingLogger.e(TAG, "AASIST PAD model SHA-256 mismatch.")
        }
        return ok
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
                    throw IOException("Unable to create PAD model directory.")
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
                        throw IOException("HTTP ${response.code} downloading AASIST PAD model.")
                    }
                    val body = response.body ?: throw IOException("Empty response body for PAD model.")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                if (isCancelled.get()) throw IOException("Download cancelled by user.")
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                onProgress(downloaded, EXPECTED_SIZE_BYTES)
                            }
                            output.flush()
                        }
                    }
                    val sha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (tmpFile.length() != EXPECTED_SIZE_BYTES || !sha.equals(EXPECTED_SHA256, ignoreCase = true)) {
                        tmpFile.delete()
                        throw IOException("AASIST PAD model integrity check failed (SHA-256 mismatch).")
                    }
                }

                val moved = tmpFile.renameTo(modelFile) || (modelFile.delete() && tmpFile.renameTo(modelFile))
                if (!moved) {
                    tmpFile.delete()
                    throw IOException("Failed to persist verified AASIST PAD model.")
                }
                markerFile.writeText("model=$MODEL_ID\ninstalledAt=${System.currentTimeMillis()}\n")
                currentCall = null
                onProgress(EXPECTED_SIZE_BYTES, EXPECTED_SIZE_BYTES)
                onComplete(true, null)
            } catch (e: Exception) {
                currentCall = null
                if (tmpFile.exists()) tmpFile.delete()
                RedactingLogger.e(TAG, "AASIST PAD model download failed", e)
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
            RedactingLogger.e(TAG, "Failed to delete PAD model directory", e)
            false
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "AasistPadModelMgr"
        private const val MODEL_DIR_NAME = "pad_models"
        private const val MARKER_FILE_NAME = ".installed"

        const val MODEL_ID = "aasist_asvspoof2019_la_fp32"
        const val MODEL_FILE_NAME = "aasist.onnx"
        const val MODEL_LICENSE = "MIT (clovaai/aasist / SpeechAntiSpoofingBenchmarks/AASIST)"
        const val OFFICIAL_MODEL_URL =
            "https://huggingface.co/SpeechAntiSpoofingBenchmarks/AASIST/resolve/main/aasist.onnx"
        const val EXPECTED_SIZE_BYTES = 1_615_195L
        const val EXPECTED_SHA256 =
            "130e536266b7c537f9a13029e1612a9f392fd1cc827783683b6d1c062a3db5e1"
        const val REQUIRED_SAMPLES = 64_600 // ~4.04 s at 16 kHz
    }
}
