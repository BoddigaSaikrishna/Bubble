package com.app.assistant.tts

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Pure-Java safe `.tar.bz2` archive extractor replacing external `ProcessBuilder("tar", ...)`.
 *
 * Security defenses:
 * - Strict canonical-path Zip-Slip rejection (blocks `..`, absolute paths, root escapes).
 * - Rejects symlinks, hard links, FIFOs, and device nodes.
 * - Enforces file-count, single-file-size, and total-extracted-size limits (decompression bomb defense).
 */
object SafeTarBz2Extractor {

    const val DEFAULT_MAX_FILES = 64
    const val DEFAULT_MAX_SINGLE_FILE_BYTES = 256L * 1024L * 1024L
    const val DEFAULT_MAX_TOTAL_BYTES = 512L * 1024L * 1024L

    data class ExtractionResult(
        val success: Boolean,
        val extractedFileCount: Int = 0,
        val totalBytesWritten: Long = 0L,
        val errorMessage: String? = null
    )

    fun extract(
        archiveFile: File,
        targetDir: File,
        maxFiles: Int = DEFAULT_MAX_FILES,
        maxSingleFileBytes: Long = DEFAULT_MAX_SINGLE_FILE_BYTES,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES
    ): ExtractionResult {
        if (!archiveFile.exists() || !archiveFile.isFile) {
            return ExtractionResult(false, errorMessage = "Archive file does not exist.")
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            return ExtractionResult(false, errorMessage = "Unable to create extraction directory.")
        }

        val canonicalTarget = targetDir.canonicalFile
        val canonicalTargetPrefix = canonicalTarget.path + File.separator
        var fileCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(16 * 1024)

        return try {
            FileInputStream(archiveFile).use { fis ->
                BufferedInputStream(fis).use { bis ->
                    BZip2CompressorInputStream(bis).use { bzis ->
                        TarArchiveInputStream(bzis).use { tis ->
                            while (true) {
                                val entry = tis.nextEntry ?: break
                                val rawName = entry.name

                                // Reject unsafe entry types (symlinks, hard links, device nodes).
                                if (entry.isSymbolicLink || entry.isLink) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Archive rejected: contains link entry ($rawName)."
                                    )
                                }
                                if (!entry.isFile && !entry.isDirectory) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Archive rejected: contains unsupported special entry ($rawName)."
                                    )
                                }

                                // Reject path traversal and absolute names before touching disk.
                                if (!isSafeRelativePath(rawName)) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Archive rejected: unsafe path traversal entry ($rawName)."
                                    )
                                }

                                val outFile = File(canonicalTarget, rawName).canonicalFile
                                val outPath = outFile.path
                                if (outPath != canonicalTarget.path && !outPath.startsWith(canonicalTargetPrefix)) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Archive rejected: entry escapes target directory ($rawName)."
                                    )
                                }

                                if (entry.isDirectory) {
                                    if (!outFile.exists() && !outFile.mkdirs()) {
                                        return ExtractionResult(
                                            false,
                                            fileCount,
                                            totalBytes,
                                            "Failed to create directory for $rawName."
                                        )
                                    }
                                    continue
                                }

                                fileCount++
                                if (fileCount > maxFiles) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Archive rejected: exceeded max file limit ($maxFiles)."
                                    )
                                }

                                val parent = outFile.parentFile
                                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                                    return ExtractionResult(
                                        false,
                                        fileCount,
                                        totalBytes,
                                        "Failed to create parent directory for $rawName."
                                    )
                                }

                                var entryBytes = 0L
                                FileOutputStream(outFile).use { fos ->
                                    var read: Int
                                    while (tis.read(buffer).also { read = it } != -1) {
                                        entryBytes += read
                                        totalBytes += read
                                        if (entryBytes > maxSingleFileBytes) {
                                            return ExtractionResult(
                                                false,
                                                fileCount,
                                                totalBytes,
                                                "Archive rejected: file $rawName exceeded single-file limit."
                                            )
                                        }
                                        if (totalBytes > maxTotalBytes) {
                                            return ExtractionResult(
                                                false,
                                                fileCount,
                                                totalBytes,
                                                "Archive rejected: total extracted size exceeded limit."
                                            )
                                        }
                                        fos.write(buffer, 0, read)
                                    }
                                    fos.flush()
                                }
                            }
                        }
                    }
                }
            }
            ExtractionResult(true, fileCount, totalBytes, null)
        } catch (e: Exception) {
            ExtractionResult(false, fileCount, totalBytes, "Archive extraction failed: ${e.message ?: "corrupt archive"}")
        }
    }

    internal fun isSafeRelativePath(rawName: String): Boolean {
        if (rawName.isBlank()) return false
        if (rawName.contains('\u0000')) return false
        val normalized = rawName.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        // Reject Windows drive prefixes such as C:/...
        if (normalized.length >= 2 && normalized[0].isLetter() && normalized[1] == ':') return false
        val segments = normalized.split('/')
        return segments.none { it == ".." }
    }
}
