package com.app.assistant.speech

import android.content.Context
import com.app.assistant.common.RedactingLogger
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class SpeechModelManager(private val context: Context) {

    private val modelDir = File(context.filesDir, "sherpa-onnx")
    private val markerFile = File(modelDir, ".installed")

    data class ModelFileDesc(
        val url: String,
        val localName: String,
        val expectedSizeBytes: Long,
        val expectedSha256: String
    )

    private val modelFiles = OFFICIAL_MODEL_FILES

    private var currentCall: okhttp3.Call? = null
    private val isCancelled = AtomicBoolean(false)

    // In-memory memoized verification stamp (localName -> "size:lastModified") to avoid re-hashing 652 MB per utterance.
    private val verifiedFileStamps = mutableMapOf<String, String>()

    fun getModelDirectory(): File = modelDir

    fun isModelDownloaded(): Boolean {
        if (!modelDir.exists() || !markerFile.exists()) return false
        return modelFiles.all { fileDesc ->
            val file = File(modelDir, fileDesc.localName)
            file.exists() && file.length() == fileDesc.expectedSizeBytes
        }
    }

    /**
     * Verifies exact byte length and SHA-256 digest of every Parakeet + Silero VAD file against
     * official HuggingFace LFS metadata before loading into Sherpa-ONNX.
     */
    @Synchronized
    fun validateInstalledModel(): Boolean {
        if (!modelDir.exists()) return false
        for (fileDesc in modelFiles) {
            val file = File(modelDir, fileDesc.localName)
            if (!file.exists() || file.length() != fileDesc.expectedSizeBytes) {
                verifiedFileStamps.remove(fileDesc.localName)
                RedactingLogger.e("SpeechModelManager", "Integrity check failed (size mismatch) for ${fileDesc.localName}")
                return false
            }
            val stamp = "${file.length()}:${file.lastModified()}"
            if (verifiedFileStamps[fileDesc.localName] == stamp) {
                continue
            }
            val sha = computeSha256(file)
            if (!sha.equals(fileDesc.expectedSha256, ignoreCase = true)) {
                verifiedFileStamps.remove(fileDesc.localName)
                RedactingLogger.e("SpeechModelManager", "Integrity check failed (SHA-256 mismatch) for ${fileDesc.localName}")
                return false
            }
            verifiedFileStamps[fileDesc.localName] = stamp
        }
        return true
    }

    fun deleteLocalModel(): Boolean {
        verifiedFileStamps.clear()
        if (!modelDir.exists()) return true
        var allDeleted = true
        if (markerFile.exists()) {
            if (!markerFile.delete()) allDeleted = false
        }
        modelFiles.forEach { fileDesc ->
            val file = File(modelDir, fileDesc.localName)
            if (file.exists()) {
                val deleted = file.delete()
                if (!deleted) allDeleted = false
            }
            // delete any tmp files too
            val tmpFile = File(modelDir, "${fileDesc.localName}.tmp")
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
        return allDeleted
    }

    fun getEncoderPath(): String = File(modelDir, "parakeet-encoder.onnx").absolutePath
    fun getDecoderPath(): String = File(modelDir, "parakeet-decoder.onnx").absolutePath
    fun getJoinerPath(): String = File(modelDir, "parakeet-joiner.onnx").absolutePath
    fun getTokensPath(): String = File(modelDir, "parakeet-tokens.txt").absolutePath
    fun getVadPath(): String = File(modelDir, "silero_vad.onnx").absolutePath

    suspend fun downloadModel(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        isCancelled.set(false)
        withContext(Dispatchers.IO) {
            try {
                if (!modelDir.exists()) {
                    modelDir.mkdirs()
                }

                // Compute total expected size from pinned metadata
                val totalBytes = modelFiles.sumOf { it.expectedSizeBytes }

                var cumulativeDownloaded = 0L

                for (fileDesc in modelFiles) {
                    val targetFile = File(modelDir, fileDesc.localName)

                    // Skip if file already matches pinned size and SHA-256
                    if (targetFile.exists() &&
                        targetFile.length() == fileDesc.expectedSizeBytes &&
                        computeSha256(targetFile).equals(fileDesc.expectedSha256, ignoreCase = true)
                    ) {
                        verifiedFileStamps[fileDesc.localName] = "${targetFile.length()}:${targetFile.lastModified()}"
                        cumulativeDownloaded += targetFile.length()
                        onProgress(cumulativeDownloaded, totalBytes)
                        continue
                    }

                    // Otherwise, download and stream-verify SHA-256
                    val tmpFile = File(modelDir, "${fileDesc.localName}.tmp")
                    if (tmpFile.exists()) {
                        tmpFile.delete()
                    }

                    val request = Request.Builder()
                        .url(fileDesc.url)
                        .build()

                    val call = client.newCall(request)
                    currentCall = call

                    if (isCancelled.get()) {
                        throw IOException("Download cancelled by user")
                    }

                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("Failed to download ${fileDesc.localName}: HTTP ${response.code}")
                        }

                        val responseBody = response.body ?: throw IOException("Empty response body for ${fileDesc.localName}")

                        responseBody.byteStream().use { inputStream ->
                            FileOutputStream(tmpFile).use { outputStream ->
                                val buffer = ByteArray(1024 * 64) // 64kb buffer
                                var bytesRead: Int
                                var fileDownloaded = 0L

                                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                                    if (isCancelled.get()) {
                                        throw IOException("Download cancelled by user")
                                    }
                                    outputStream.write(buffer, 0, bytesRead)
                                    digest.update(buffer, 0, bytesRead)
                                    fileDownloaded += bytesRead
                                    onProgress(cumulativeDownloaded + fileDownloaded, totalBytes)
                                }
                                outputStream.flush()
                            }
                        }
                    }

                    if (isCancelled.get()) {
                        throw IOException("Download cancelled by user")
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (tmpFile.length() != fileDesc.expectedSizeBytes ||
                        !actualSha.equals(fileDesc.expectedSha256, ignoreCase = true)
                    ) {
                        tmpFile.delete()
                        throw IOException("Integrity check failed for ${fileDesc.localName} (size or SHA-256 mismatch).")
                    }

                    // Rename verified tmp file to actual
                    val renamed = tmpFile.renameTo(targetFile) || (targetFile.delete() && tmpFile.renameTo(targetFile))
                    if (renamed) {
                        verifiedFileStamps[fileDesc.localName] = "${targetFile.length()}:${targetFile.lastModified()}"
                        cumulativeDownloaded += targetFile.length()
                        onProgress(cumulativeDownloaded, totalBytes)
                    } else {
                        throw IOException("Failed to rename temporary file for ${fileDesc.localName}")
                    }
                }

                // All files successfully downloaded and SHA-256 verified: write marker file
                markerFile.writeText("version=2\nsha256_verified=true\ntimestamp=${System.currentTimeMillis()}\n")

                currentCall = null
                onComplete(true, null)

            } catch (e: java.lang.Exception) {
                currentCall = null
                RedactingLogger.e("SpeechModelManager", "Error downloading speech models", e)
                
                // Clean up any remaining .tmp files
                modelFiles.forEach { fileDesc ->
                    val tmpFile = File(modelDir, "${fileDesc.localName}.tmp")
                    if (tmpFile.exists()) {
                        tmpFile.delete()
                    }
                }

                val msg = if (isCancelled.get()) "Download cancelled." else e.message ?: "Unknown error"
                onComplete(false, msg)
            }
        }
    }

    fun cancelDownload() {
        isCancelled.set(true)
        currentCall?.cancel()
        currentCall = null
    }

    private fun computeSha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        // Verified against official HuggingFace LFS pointers (csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8 & csukuangfj/vad).
        val OFFICIAL_MODEL_FILES = listOf(
            ModelFileDesc(
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/encoder.int8.onnx",
                localName = "parakeet-encoder.onnx",
                expectedSizeBytes = 652_282_309L,
                expectedSha256 = "928beda4b0aeebed5f577a60d7047a798228073fc3d32782ed3e7526f5760353"
            ),
            ModelFileDesc(
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/decoder.int8.onnx",
                localName = "parakeet-decoder.onnx",
                expectedSizeBytes = 7_257_753L,
                expectedSha256 = "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41"
            ),
            ModelFileDesc(
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/joiner.int8.onnx",
                localName = "parakeet-joiner.onnx",
                expectedSizeBytes = 1_739_080L,
                expectedSha256 = "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428"
            ),
            ModelFileDesc(
                url = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/tokens.txt",
                localName = "parakeet-tokens.txt",
                expectedSizeBytes = 9_384L,
                expectedSha256 = "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"
            ),
            ModelFileDesc(
                url = "https://huggingface.co/csukuangfj/vad/resolve/main/silero_vad.onnx",
                localName = "silero_vad.onnx",
                expectedSizeBytes = 1_807_522L,
                expectedSha256 = "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28"
            )
        )
    }
}
