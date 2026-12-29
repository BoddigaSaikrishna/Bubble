package com.app.assistant.voice

import android.content.Context
import com.app.assistant.common.RedactingLogger
import com.app.assistant.tts.SafeTarBz2Extractor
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
 * Manages download, SHA-256 integrity validation, storage, keyword generation, and deletion
 * of the Sherpa-ONNX GigaSpeech 3.3M Zipformer KeywordSpotter INT8 model (~6.0 MB installed).
 *
 * License & provenance: Apache License 2.0 (`k2-fsa/sherpa-onnx` `kws-models` release).
 * Downloads individual files from the HuggingFace mirror first, falling back to the official
 * GitHub `.tar.bz2` release archive extracted safely via [SafeTarBz2Extractor]. Every file is
 * verified against pinned exact byte sizes and SHA-256 digests before installation.
 */
class WakeWordModelManager(
    private val context: Context,
    private val includeBareBubblyKeywordProvider: () -> Boolean = { false }
) {

    data class ModelFileSpec(
        val url: String,
        val localName: String,
        val expectedSizeBytes: Long,
        val expectedSha256: String
    )

    private val modelDir = File(context.filesDir, MODEL_DIR_NAME)
    private val markerFile = File(modelDir, MARKER_FILE_NAME)
    private val keywordsFile = File(modelDir, KEYWORDS_FILE_NAME)

    private var currentCall: Call? = null
    private val isCancelled = AtomicBoolean(false)

    fun getModelDirectory(): File = modelDir
    fun getEncoderPath(): String = File(modelDir, ENCODER_FILE).absolutePath
    fun getDecoderPath(): String = File(modelDir, DECODER_FILE).absolutePath
    fun getJoinerPath(): String = File(modelDir, JOINER_FILE).absolutePath
    fun getTokensPath(): String = File(modelDir, TOKENS_FILE).absolutePath
    fun getKeywordsPath(): String = keywordsFile.absolutePath

    /**
     * Checks whether all required KWS files exist and match their expected byte sizes.
     * For full SHA-256 verification, call [validateInstalledModel].
     */
    fun isModelDownloaded(): Boolean {
        if (!modelDir.exists() || !markerFile.exists()) return false
        return REQUIRED_FILES.all { spec ->
            val file = File(modelDir, spec.localName)
            file.exists() && file.length() == spec.expectedSizeBytes
        } && ensureKeywordsFile()
    }

    /**
     * Verifies exact SHA-256 checksums for every installed KWS model file and regenerates `keywords.txt`.
     */
    fun validateInstalledModel(): Boolean {
        if (!modelDir.exists()) return false
        for (spec in REQUIRED_FILES) {
            val file = File(modelDir, spec.localName)
            if (!file.exists() || file.length() != spec.expectedSizeBytes) {
                RedactingLogger.w(TAG, "Validation failed (size/missing): ${spec.localName}")
                return false
            }
            val actualHash = computeSha256(file)
            if (!actualHash.equals(spec.expectedSha256, ignoreCase = true)) {
                RedactingLogger.e(TAG, "Validation failed (SHA-256 mismatch): ${spec.localName}")
                return false
            }
        }
        return ensureKeywordsFile()
    }

    fun ensureKeywordsFile(includeBareBubbly: Boolean = includeBareBubblyKeywordProvider()): Boolean {
        return try {
            val tokensFile = File(modelDir, TOKENS_FILE)
            if (!tokensFile.exists()) return false
            val vocab = KeywordTokenizer.loadVocabulary(tokensFile)
            val content = KeywordTokenizer.buildBubblyKeywordsContent(
                vocabulary = vocab,
                includeBareBubbly = includeBareBubbly
            )
            if (!keywordsFile.exists() || keywordsFile.readText(Charsets.UTF_8) != content) {
                keywordsFile.writeText(content, Charsets.UTF_8)
            }
            keywordsFile.exists() && keywordsFile.length() > 0L
        } catch (e: Exception) {
            RedactingLogger.e(TAG, "Failed to generate keywords.txt", e)
            false
        }
    }

    suspend fun downloadModel(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        isCancelled.set(false)
        withContext(Dispatchers.IO) {
            try {
                if (!modelDir.exists() && !modelDir.mkdirs()) {
                    throw IOException("Unable to create wake-word model directory.")
                }

                val mirrorError = tryDownloadFromMirror(client, onProgress)
                if (mirrorError != null) {
                    if (isCancelled.get()) {
                        throw IOException("Download cancelled by user.")
                    }
                    RedactingLogger.w(TAG, "Mirror download failed ($mirrorError); trying official k2-fsa archive fallback.")
                    cleanupTempFiles()
                    downloadFromOfficialArchiveFallback(client, onProgress)
                }

                if (!ensureKeywordsFile()) {
                    throw IOException("Failed to generate BUBBLY wake-word keyword tokens.")
                }

                markerFile.writeText("model=kws-zipformer-gigaspeech-3.3M\nlicense=Apache-2.0\ninstalledAt=${System.currentTimeMillis()}\n")
                currentCall = null
                onComplete(true, null)
            } catch (e: Exception) {
                currentCall = null
                cleanupTempFiles()
                RedactingLogger.e(TAG, "Wake-word model download failed", e)
                val msg = if (isCancelled.get()) "Download cancelled." else e.message ?: "Download failed."
                onComplete(false, msg)
            }
        }
    }

    private fun tryDownloadFromMirror(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): String? {
        return try {
            val totalBytes = REQUIRED_FILES.sumOf { it.expectedSizeBytes }
            var cumulativeBytes = 0L

            for (spec in REQUIRED_FILES) {
                val targetFile = File(modelDir, spec.localName)
                if (targetFile.exists() && targetFile.length() == spec.expectedSizeBytes &&
                    computeSha256(targetFile).equals(spec.expectedSha256, ignoreCase = true)
                ) {
                    cumulativeBytes += targetFile.length()
                    onProgress(cumulativeBytes, totalBytes)
                    continue
                }

                val tmpFile = File(modelDir, "${spec.localName}.tmp")
                if (tmpFile.exists()) tmpFile.delete()
                if (isCancelled.get()) throw IOException("Download cancelled by user.")

                val request = Request.Builder().url(spec.url).build()
                val call = client.newCall(request)
                currentCall = call

                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} downloading ${spec.localName}")
                    }
                    val body = resp.body ?: throw IOException("Empty response body for ${spec.localName}")
                    val digest = MessageDigest.getInstance("SHA-256")
                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var read: Int
                            var fileBytes = 0L
                            while (input.read(buffer).also { read = it } != -1) {
                                if (isCancelled.get()) throw IOException("Download cancelled by user.")
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                fileBytes += read
                                onProgress(cumulativeBytes + fileBytes, totalBytes)
                            }
                            output.flush()
                        }
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (tmpFile.length() != spec.expectedSizeBytes ||
                        !actualSha.equals(spec.expectedSha256, ignoreCase = true)
                    ) {
                        tmpFile.delete()
                        throw IOException("Integrity check failed for ${spec.localName}.")
                    }
                }

                val moved = tmpFile.renameTo(targetFile) || (targetFile.delete() && tmpFile.renameTo(targetFile))
                if (!moved) {
                    tmpFile.delete()
                    throw IOException("Failed to save ${spec.localName}.")
                }
                cumulativeBytes += targetFile.length()
                onProgress(cumulativeBytes, totalBytes)
            }
            null
        } catch (e: Exception) {
            e.message ?: "Mirror download failed."
        }
    }

    private fun downloadFromOfficialArchiveFallback(
        client: OkHttpClient,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        val tempArchive = File(context.cacheDir, "kws-gigaspeech-3.3M.tar.bz2")
        val extractDir = File(context.cacheDir, "kws-extract-${System.nanoTime()}")
        try {
            if (tempArchive.exists()) tempArchive.delete()
            val request = Request.Builder().url(OFFICIAL_ARCHIVE_URL).build()
            val call = client.newCall(request)
            currentCall = call

            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Official archive fallback failed (HTTP ${resp.code}).")
                }
                val body = resp.body ?: throw IOException("Empty official KWS archive response.")
                val expectedTotal = body.contentLength().takeIf { it > 0L } ?: OFFICIAL_ARCHIVE_SIZE_BYTES
                if (expectedTotal > MAX_ARCHIVE_BYTES) {
                    throw IOException("Official KWS archive exceeded safety size limit.")
                }
                body.byteStream().use { input ->
                    FileOutputStream(tempArchive).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var read: Int
                        var written = 0L
                        while (input.read(buffer).also { read = it } != -1) {
                            if (isCancelled.get()) throw IOException("Download cancelled by user.")
                            written += read
                            if (written > MAX_ARCHIVE_BYTES) {
                                throw IOException("Official KWS archive download exceeded safety limit.")
                            }
                            output.write(buffer, 0, read)
                            onProgress(written, expectedTotal)
                        }
                        output.flush()
                    }
                }
            }

            if (tempArchive.length() != OFFICIAL_ARCHIVE_SIZE_BYTES) {
                throw IOException("Official KWS archive size mismatch (${tempArchive.length()} B).")
            }

            val extraction = SafeTarBz2Extractor.extract(
                archiveFile = tempArchive,
                targetDir = extractDir,
                maxFiles = 64,
                maxSingleFileBytes = 32L * 1024L * 1024L,
                maxTotalBytes = 64L * 1024L * 1024L
            )
            if (!extraction.success) {
                throw IOException(extraction.errorMessage ?: "Failed to safely extract KWS archive.")
            }

            val installError = installVerifiedFilesFromExtractedDir(
                extractedRoot = extractDir,
                targetModelDir = modelDir,
                specs = REQUIRED_FILES
            )
            if (installError != null) {
                throw IOException(installError)
            }
        } finally {
            tempArchive.delete()
            extractDir.deleteRecursively()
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
            RedactingLogger.e(TAG, "Failed to delete wake-word model directory", e)
            false
        }
    }

    private fun cleanupTempFiles() {
        REQUIRED_FILES.forEach { spec ->
            val tmp = File(modelDir, "${spec.localName}.tmp")
            if (tmp.exists()) tmp.delete()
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
        private const val TAG = "WakeWordModelManager"
        private const val MODEL_DIR_NAME = "sherpa-onnx-kws"
        private const val MARKER_FILE_NAME = ".installed"
        private const val KEYWORDS_FILE_NAME = "keywords.txt"

        private const val BASE_URL =
            "https://huggingface.co/mobilebytesensei/sherpa-onnx-kws-zipformer-gigaspeech-3.3M/resolve/main"

        const val ENCODER_FILE = "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
        const val DECODER_FILE = "decoder-epoch-12-avg-2-chunk-16-left-64.onnx"
        const val JOINER_FILE = "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
        const val TOKENS_FILE = "tokens.txt"

        const val OFFICIAL_ARCHIVE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"
        const val OFFICIAL_ARCHIVE_SIZE_BYTES = 17_626_723L
        private const val MAX_ARCHIVE_BYTES = 32L * 1024L * 1024L
        const val MODEL_LICENSE = "Apache-2.0"

        /**
         * Finds, SHA-256 validates, and atomically copies every required KWS file from an
         * extracted archive tree into [targetModelDir]. Returns null on success, or a safe error.
         */
        internal fun installVerifiedFilesFromExtractedDir(
            extractedRoot: File,
            targetModelDir: File,
            specs: List<ModelFileSpec>
        ): String? {
            if (!targetModelDir.exists() && !targetModelDir.mkdirs()) {
                return "Unable to create wake-word model directory."
            }
            val filesByName = extractedRoot.walkTopDown()
                .filter { it.isFile }
                .associateBy { it.name }

            val staged = mutableListOf<Pair<File, File>>()
            return try {
                for (spec in specs) {
                    val source = filesByName[spec.localName]
                        ?: return "Fallback archive is missing required file: ${spec.localName}."
                    if (source.length() != spec.expectedSizeBytes) {
                        return "Fallback file size mismatch for ${spec.localName}."
                    }
                    val actualSha = computeSha256Internal(source)
                    if (!actualSha.equals(spec.expectedSha256, ignoreCase = true)) {
                        return "Fallback SHA-256 mismatch for ${spec.localName}."
                    }
                    val tmp = File(targetModelDir, "${spec.localName}.tmp")
                    source.copyTo(tmp, overwrite = true)
                    staged.add(tmp to File(targetModelDir, spec.localName))
                }
                for ((tmp, dest) in staged) {
                    val moved = tmp.renameTo(dest) || (dest.delete() && tmp.renameTo(dest))
                    if (!moved) return "Failed to install ${dest.name}."
                }
                null
            } catch (e: Exception) {
                staged.forEach { (tmp, _) -> if (tmp.exists()) tmp.delete() }
                "Failed to install verified fallback files: ${e.message ?: "unknown error"}"
            }
        }

        private fun computeSha256Internal(file: File): String {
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

        /**
         * Expected file sizes and SHA-256 digests verified directly against the official
         * k2-fsa/sherpa-onnx `kws-models` GitHub release archive.
         */
        val REQUIRED_FILES: List<ModelFileSpec> = listOf(
            ModelFileSpec(
                url = "$BASE_URL/$ENCODER_FILE",
                localName = ENCODER_FILE,
                expectedSizeBytes = 4_807_159L,
                expectedSha256 = "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678"
            ),
            ModelFileSpec(
                url = "$BASE_URL/$DECODER_FILE",
                localName = DECODER_FILE,
                expectedSizeBytes = 1_063_189L,
                expectedSha256 = "f61ebd3eed3773a44d088d53dfae92dbb6aec4839f4dcaee2d402414741663a3"
            ),
            ModelFileSpec(
                url = "$BASE_URL/$JOINER_FILE",
                localName = JOINER_FILE,
                expectedSizeBytes = 163_380L,
                expectedSha256 = "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c"
            ),
            ModelFileSpec(
                url = "$BASE_URL/$TOKENS_FILE",
                localName = TOKENS_FILE,
                expectedSizeBytes = 5_006L,
                expectedSha256 = "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53"
            )
        )

        val TOTAL_MODEL_BYTES: Long = REQUIRED_FILES.sumOf { it.expectedSizeBytes }
    }
}
