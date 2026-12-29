package com.app.assistant.common

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Represents a safe outcome from domain, AI, security, or device operations.
 */
sealed class AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>()
    data class Failure(
        val code: ErrorCode,
        val message: String,
        val recoverable: Boolean = true,
        val cause: Throwable? = null
    ) : AppResult<Nothing>()

    enum class ErrorCode {
        NETWORK_UNAVAILABLE,
        PERMISSION_DENIED,
        MICROPHONE_UNAVAILABLE,
        VOICE_AUTH_FAILED,
        VOICE_AUTH_NOT_CONFIGURED,
        SPOOF_DETECTED,
        LOCKED_OUT,
        BIOMETRIC_REQUIRED,
        BIOMETRIC_FAILED,
        AI_PROVIDER_ERROR,
        INVALID_INPUT,
        INVALID_INTENT,
        UNSUPPORTED_ACTION,
        CONFIRMATION_REQUIRED,
        STORAGE_ERROR,
        UNKNOWN
    }
}

/**
 * Provides injectable dispatchers so coroutines remain deterministic in unit tests.
 */
interface DispatcherProvider {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
}

object DefaultDispatcherProvider : DispatcherProvider {
    override val main: CoroutineDispatcher get() = Dispatchers.Main
    override val io: CoroutineDispatcher get() = Dispatchers.IO
    override val default: CoroutineDispatcher get() = Dispatchers.Default
}

/**
 * Logs operational telemetry safely while redacting credentials, numbers, and raw private content.
 */
object RedactingLogger {
    private val keyPattern = Regex(
        "(sk-[A-Za-z0-9_\\-]{8,}|gsk_[A-Za-z0-9_\\-]{8,}|AIza[A-Za-z0-9_\\-]{8,}|Bearer\\s+[A-Za-z0-9._\\-]{8,}|([?&]key=)[A-Za-z0-9_\\-]{8,}|(x-api-key\\s*[:=]\\s*)[^\\s,;]+)",
        RegexOption.IGNORE_CASE
    )
    private val emailPattern = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val phonePattern = Regex("\\b\\+?\\d[\\d\\s\\-]{6,}\\d\\b")

    fun redact(raw: String): String {
        return raw
            .replace(keyPattern) { match ->
                val queryPrefix = match.groupValues.getOrNull(2).orEmpty()
                val headerPrefix = match.groupValues.getOrNull(3).orEmpty()
                when {
                    queryPrefix.isNotEmpty() -> "${queryPrefix}[REDACTED_KEY]"
                    headerPrefix.isNotEmpty() -> "${headerPrefix}[REDACTED_KEY]"
                    else -> "[REDACTED_KEY]"
                }
            }
            .replace(emailPattern, "[REDACTED_EMAIL]")
            .replace(phonePattern, "[REDACTED_PHONE]")
    }

    fun d(tag: String, message: String) {
        try {
            Log.d(tag, redact(message))
        } catch (_: Throwable) {
            // Safe no-op in pure JVM unit tests
        }
    }

    fun i(tag: String, message: String) {
        try {
            Log.i(tag, redact(message))
        } catch (_: Throwable) {
            // Safe no-op in pure JVM unit tests
        }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.w(tag, redact(message), throwable)
            } else {
                Log.w(tag, redact(message))
            }
        } catch (_: Throwable) {
            // Safe no-op in pure JVM unit tests
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        try {
            if (throwable != null) {
                Log.e(tag, redact(message), throwable)
            } else {
                Log.e(tag, redact(message))
            }
        } catch (_: Throwable) {
            // Safe no-op in pure JVM unit tests
        }
    }
}
