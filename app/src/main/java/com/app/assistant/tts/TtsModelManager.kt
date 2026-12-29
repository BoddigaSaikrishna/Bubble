package com.app.assistant.tts

import android.content.Context
import com.app.assistant.common.RedactingLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Downloads, size-verifies, safely extracts (pure-Java [SafeTarBz2Extractor]), and validates
 * the Supertonic-3 INT8 offline TTS model for Sherpa-ONNX.
 *
 * Integrity honesty note:
 * - Official GitHub release (`k2-fsa/sherpa-onnx` `tts-models` tag) reports exact archive
 *   `Content-Length = 128,774,318` bytes, but does NOT publish a separate SHA-256 manifest.
 * - We verify the exact archive byte length and optional caller-pinned [pinnedSha256], extract
 *   with strict Zip-Slip/symlink/bomb defenses, and validate extracted model files before use.
 */
class TtsModelManager(
    private val context: Context,
    private val pinnedSha256: String? = null
) {

    private val baseDir = File(context.filesDir, BASE_DIR_NAME)
    private val modelDir = File(baseDir, MODEL_SUBDIR_NAME)

    private var currentCall: okhttp3.Call? = null
    private val isCancelled = AtomicBoolean(false)

    fun isModelDownloaded(): Boolean {
        return REQUIRED_FILES.all { name ->
            val file = File(modelDir, name)
            file.exists() && file.length() > 0L
        }
    }

    /**
     * Validates that all required Supertonic-3 artifacts exist, are non-trivial, and that
     * `tts.json` begins as a JSON object before loading into native TTS runtime.
     */
    fun validateInstalledModel(): Boolean {
        if (!isModelDownloaded()) return false
        val onnxFiles = listOf(
            "duration_predictor.int8.onnx",
            "text_encoder.int8.onnx",
            "vector_estimator.int8.onnx",
            "vocoder.int8.onnx"
        )
        if (onnxFiles.any { File(modelDir, it).length() < MIN_ONNX_FILE_BYTES }) {
            return false
        }
        val ttsJson = File(modelDir, "tts.json")
        return try {
            val head = ttsJson.inputStream().bufferedReader().use { it.readLine()?.trim().orEmpty() }
            head.startsWith("{")
        } catch (_: Exception) {
            false
        }
    }

    fun deleteLocalModel(): Boolean {
        return deleteDirectory(modelDir)
    }

    private fun deleteDirectory(dir: File): Boolean {
        if (!dir.exists()) return true
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { child -> deleteDirectory(child) }
        }
        return dir.delete()
    }

    suspend fun downloadModel(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        isCancelled.set(false)
        withContext(Dispatchers.IO) {
            val tempArchive = File(context.cacheDir, "$MODEL_SUBDIR_NAME.tar.bz2")
            try {
                if (tempArchive.exists()) tempArchive.delete()
                if (!baseDir.exists()) baseDir.mkdirs()

                val request = Request.Builder().url(OFFICIAL_DOWNLOAD_URL).build()
                val call = client.newCall(request)
                currentCall = call

                if (isCancelled.get()) throw IOException("Download cancelled by user")

                val digest = MessageDigest.getInstance("SHA-256")
                var downloadedBytes = 0L

                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP error code: ${response.code}")
                    }
                    val responseBody = response.body ?: throw IOException("Empty response body")
                    val totalBytes = responseBody.contentLength().takeIf { it > 0L } ?: EXPECTED_ARCHIVE_SIZE_BYTES

                    responseBody.byteStream().use { inputStream ->
                        FileOutputStream(tempArchive).use { outputStream ->
                            val buffer = ByteArray(1024 * 64)
                            var bytesRead: Int
                            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                if (isCancelled.get()) throw IOException("Download cancelled by user")
                                outputStream.write(buffer, 0, bytesRead)
                                digest.update(buffer, 0, bytesRead)
                                downloadedBytes += bytesRead
                                onProgress(downloadedBytes, totalBytes)
                            }
                            outputStream.flush()
                        }
                    }
                }

                if (isCancelled.get()) throw IOException("Download cancelled by user")

                if (tempArchive.length() != EXPECTED_ARCHIVE_SIZE_BYTES) {
                    throw IOException(
                        "TTS archive size mismatch (got ${tempArchive.length()} B, expected $EXPECTED_ARCHIVE_SIZE_BYTES B)."
                    )
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!pinnedSha256.isNullOrBlank() && !actualSha.equals(pinnedSha256, ignoreCase = true)) {
                    throw IOException("TTS archive SHA-256 mismatch against pinned digest.")
                }

                onProgress(EXPECTED_ARCHIVE_SIZE_BYTES, EXPECTED_ARCHIVE_SIZE_BYTES)

                val extraction = SafeTarBz2Extractor.extract(tempArchive, baseDir)
                if (!extraction.success) {
                    deleteLocalModel()
                    onComplete(false, extraction.errorMessage ?: "Safe archive extraction failed.")
                    return@withContext
                }

                if (validateInstalledModel()) {
                    RedactingLogger.i(TAG, "TTS model extracted (${extraction.extractedFileCount} files, sha256=$actualSha)")
                    onComplete(true, null)
                } else {
                    deleteLocalModel()
                    onComplete(false, "Downloaded TTS model failed file integrity validation.")
                }
            } catch (e: Exception) {
                RedactingLogger.e(TAG, "Error downloading/extracting TTS model", e)
                val msg = if (isCancelled.get()) "Download cancelled." else e.message ?: "Unknown error"
                onComplete(false, msg)
            } finally {
                currentCall = null
                if (tempArchive.exists()) tempArchive.delete()
            }
        }
    }

    fun cancelDownload() {
        isCancelled.set(true)
        currentCall?.cancel()
        currentCall = null
    }

    companion object {
        private const val TAG = "TtsModelManager"
        private const val BASE_DIR_NAME = "sherpa-onnx-tts"
        const val MODEL_SUBDIR_NAME = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
        const val OFFICIAL_DOWNLOAD_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
        const val EXPECTED_ARCHIVE_SIZE_BYTES = 128_774_318L
        private const val MIN_ONNX_FILE_BYTES = 1_024L

        val REQUIRED_FILES = listOf(
            "duration_predictor.int8.onnx",
            "text_encoder.int8.onnx",
            "vector_estimator.int8.onnx",
            "vocoder.int8.onnx",
            "tts.json",
            "unicode_indexer.bin",
            "voice.bin"
        )
    }
}
