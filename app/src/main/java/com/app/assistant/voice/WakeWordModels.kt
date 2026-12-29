package com.app.assistant.voice

import android.speech.SpeechRecognizer
import com.app.assistant.common.AppResult
import java.io.File

/**
 * Runtime state of the foreground "Hey Bubbly" wake-word service.
 */
enum class WakeWordState(val label: String) {
    STOPPED("Wake Word Off"),
    MODEL_MISSING("Model Not Installed"),
    PERMISSION_DENIED("Mic Permission Needed"),
    STARTING("Starting Wake Word"),
    LISTENING("Listening for \"Hey Bubbly\""),
    PAUSED_FOR_COMMAND("Paused for Voice Command"),
    MUTED("Microphone Muted"),
    TRIGGERED("Wake Word Detected"),
    ERROR("Wake Word Error")
}

/**
 * Event emitted when the wake-word spotter detects a configured phrase.
 * Note: Wake-word detection ONLY opens command capture — it is NOT speaker authentication.
 */
data class WakeWordDetectionEvent(
    val keyword: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Replaceable on-device wake-word spotting engine interface.
 */
interface WakeWordEngine {
    val isReady: Boolean
    fun initialize(): AppResult<Unit>
    fun acceptSamples(samples: FloatArray, sampleRate: Int = 16000): WakeWordDetectionEvent?
    fun reset()
    fun release()
}

/**
 * Converts uppercase English wake phrases into space-separated SentencePiece BPE tokens
 * validated strictly against the model's `tokens.txt` vocabulary.
 */
object KeywordTokenizer {
    private const val WORD_BOUNDARY = "\u2581" // ▁

    /**
     * Parses a Sherpa-ONNX `tokens.txt` file or lines into the set of valid token strings.
     */
    fun loadVocabulary(tokensFile: File): Set<String> {
        if (!tokensFile.exists()) return emptySet()
        return parseVocabulary(tokensFile.readLines(Charsets.UTF_8))
    }

    fun parseVocabulary(lines: List<String>): Set<String> {
        val vocab = HashSet<String>(lines.size)
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val token = trimmed.substringBefore(' ').substringBefore('\t')
            if (token.isNotEmpty()) {
                vocab.add(token)
            }
        }
        return vocab
    }

    /**
     * Tokenizes a phrase like "HEY BUBBLY" using greedy longest-match against [vocabulary].
     * Returns null if any character/subword cannot be represented in [vocabulary].
     */
    fun tokenizePhrase(phrase: String, vocabulary: Set<String>): List<String>? {
        if (vocabulary.isEmpty()) return null
        val words = phrase
            .trim()
            .uppercase()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (words.isEmpty()) return null

        val result = mutableListOf<String>()
        for (word in words) {
            var remaining = WORD_BOUNDARY + word
            while (remaining.isNotEmpty()) {
                var matched: String? = null
                for (end in remaining.length downTo 1) {
                    val candidate = remaining.substring(0, end)
                    if (candidate in vocabulary) {
                        matched = candidate
                        break
                    }
                }
                if (matched == null) return null
                result.add(matched)
                remaining = remaining.substring(matched.length)
            }
        }
        return result
    }

    /**
     * Builds the Sherpa-ONNX `keywords.txt` content for BUBBLY wake phrases.
     * By default excludes bare "BUBBLY" to reduce false activations in casual conversation;
     * set [includeBareBubbly] to true to opt into single-word wake spotting.
     * Throws [IllegalStateException] if required tokens are absent from [vocabulary].
     */
    fun buildBubblyKeywordsContent(
        vocabulary: Set<String>,
        boostingScore: Float = 1.5f,
        triggerThreshold: Float = 0.25f,
        includeBareBubbly: Boolean = false
    ): String {
        val specs = buildList {
            add(Triple("HEY BUBBLY", boostingScore, triggerThreshold))
            add(Triple("HI BUBBLY", boostingScore, triggerThreshold))
            if (includeBareBubbly) {
                add(
                    Triple(
                        "BUBBLY",
                        (boostingScore - 0.3f).coerceAtLeast(0.8f),
                        (triggerThreshold + 0.1f).coerceAtMost(0.8f)
                    )
                )
            }
        }
        val lines = mutableListOf<String>()
        for ((phrase, boost, threshold) in specs) {
            val tokens = tokenizePhrase(phrase, vocabulary) ?: continue
            val formattedBoost = formatFloat(boost)
            val formattedThreshold = formatFloat(threshold)
            lines.add("${tokens.joinToString(" ")} :$formattedBoost #$formattedThreshold")
        }
        if (lines.isEmpty()) {
            throw IllegalStateException("Wake-word vocabulary does not contain tokens for BUBBLY phrases.")
        }
        return lines.joinToString("\n") + "\n"
    }

    private fun formatFloat(value: Float): String {
        val hundredths = kotlin.math.round(value * 100f).toInt()
        val whole = hundredths / 100
        val frac = kotlin.math.abs(hundredths % 100)
        return "$whole.${frac.toString().padStart(2, '0')}"
    }
}

/**
 * Maps Android SpeechRecognizer error codes into clear, user-facing, privacy-safe messages.
 */
object VoiceErrorMapper {
    fun describeSpeechError(errorCode: Int): String = when (errorCode) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Check if another app is using the microphone."
        SpeechRecognizer.ERROR_CLIENT -> "Speech client error. Please try again."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice commands."
        SpeechRecognizer.ERROR_NETWORK -> "Network error during speech recognition. Try offline Parakeet STT in Settings."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition network request timed out."
        SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Tap the mic and try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy. Please wait a moment."
        SpeechRecognizer.ERROR_SERVER -> "Speech recognition service error. Try again or switch to offline STT."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
        10 -> "Too many speech requests. Please wait briefly."
        11 -> "Speech service disconnected."
        12 -> "Selected language is not supported by the speech engine."
        13 -> "Selected language is not downloaded yet."
        else -> "Voice input could not complete (code $errorCode). Please try again."
    }

    fun isRetriableInHandsFree(errorCode: Int): Boolean = when (errorCode) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
        SpeechRecognizer.ERROR_AUDIO -> false
        else -> true
    }
}

/**
 * Pure-Kotlin lifecycle rules keeping local wake-word detection completely independent of
 * remote AI providers and preventing bare wake phrases from reaching the LLM or causing
 * microphone ownership conflicts.
 */
object WakePhraseActivationPolicy {
    fun canRunLocalWakeWord(
        isWakeWordEnabled: Boolean,
        isModelInstalled: Boolean,
        hasMicPermission: Boolean
    ): Boolean = isWakeWordEnabled && isModelInstalled && hasMicPermission

    fun shouldInterceptAsWakePhrase(
        rawText: String,
        hasActiveLockState: Boolean,
        hasAttachments: Boolean = false
    ): Boolean = !hasActiveLockState &&
        !hasAttachments &&
        com.app.assistant.ai.LocalIntentRulesEngine.isBareWakePhrase(rawText)

    fun shouldResumeWakeWordAfterCommand(
        canRunWakeWord: Boolean,
        isHandsFreeActive: Boolean,
        isListening: Boolean,
        isVoiceProcessing: Boolean,
        isSpeaking: Boolean,
        isSecurityVoiceCapturing: Boolean,
        isWakePhraseRestartPending: Boolean,
        isRecognizerActive: Boolean,
        currentWakeWordState: WakeWordState
    ): Boolean {
        if (!canRunWakeWord || isHandsFreeActive) return false
        if (isListening || isVoiceProcessing || isSpeaking) return false
        if (isSecurityVoiceCapturing || isWakePhraseRestartPending || isRecognizerActive) return false
        return currentWakeWordState == WakeWordState.PAUSED_FOR_COMMAND ||
            currentWakeWordState == WakeWordState.TRIGGERED
    }
}

/**
 * Pure-Kotlin coordination rules for Android 10–15 Background Activity Launch (BAL) safety
 * and microphone mutual exclusion between [WakeWordForegroundService] and [ScreenCaptureService].
 */
object VoiceHandoffPolicy {
    /**
     * Returns true when a high-priority tap-to-open alert notification should be posted so a
     * wake trigger is never silently lost to OS BAL restrictions or a locked/off screen.
     */
    fun shouldPostWakeAlertNotification(
        isAppInForeground: Boolean,
        isScreenInteractive: Boolean,
        isDeviceLocked: Boolean,
        directLaunchThrew: Boolean
    ): Boolean = directLaunchThrew || !isAppInForeground || !isScreenInteractive || isDeviceLocked

    /**
     * Returns true when wake-word mic capture should stay paused because Screen Share hands-free
     * mode currently owns active voice capture.
     */
    fun shouldPauseForScreenCapture(
        isScreenCaptureActive: Boolean,
        isScreenHandsFreeActive: Boolean
    ): Boolean = isScreenCaptureActive && isScreenHandsFreeActive
}
