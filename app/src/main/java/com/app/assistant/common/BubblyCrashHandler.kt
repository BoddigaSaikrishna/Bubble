package com.app.assistant.common

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Global uncaught exception handler that logs a minimal, privacy-redacted diagnostic summary
 * before delegating cleanly to the platform's previous handler.
 *
 * Security invariants:
 * - Never swallows crashes or leaves the process running in a corrupted state.
 * - Redacts credentials, emails, and phone numbers via [RedactingLogger.redact].
 * - Never reads or logs prompts, transcripts, database records, or voice audio.
 */
object BubblyCrashHandler {
    private const val TAG = "BubblyCrash"
    private const val MAX_FRAMES = 8
    private val installed = AtomicBoolean(false)

    fun install() {
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                RedactingLogger.e(TAG, formatCrashReport(thread.name, throwable))
            } catch (_: Throwable) {
                // Never mask the original fatal exception.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    /**
     * Produces a redacted, bounded diagnostic summary safe for crash logs.
     */
    fun formatCrashReport(threadName: String, throwable: Throwable): String {
        val safeThread = RedactingLogger.redact(threadName.take(64))
        val excType = throwable.javaClass.name
        val safeMessage = RedactingLogger.redact(throwable.message.orEmpty().take(240))
        val frames = throwable.stackTrace
            .take(MAX_FRAMES)
            .joinToString(" <- ") { el ->
                "${el.className}.${el.methodName}:${el.lineNumber}"
            }
        return if (safeMessage.isNotBlank()) {
            "Uncaught thread=$safeThread type=$excType msg=$safeMessage trace=[$frames]"
        } else {
            "Uncaught thread=$safeThread type=$excType trace=[$frames]"
        }
    }
}
