package com.app.assistant.security

import com.app.assistant.common.AppResult
import java.security.SecureRandom
import kotlin.math.exp

/**
 * Outcome emitted by a neural Presentation Attack Detection (PAD) model.
 */
data class PadInferenceResult(
    val bonaFideProbability: Float,
    val spoofLogit: Float,
    val bonaFideLogit: Float,
    val isBonaFide: Boolean,
    val modelId: String
)

/**
 * Replaceable neural anti-spoofing / PAD engine interface.
 * Honest design: never returns fake bona-fide scores when the runtime or verified ONNX model is absent.
 */
interface NeuralPadEngine {
    val modelId: String
    val isBackendAvailable: Boolean
    val isReady: Boolean
    fun initialize(): AppResult<Unit>
    fun scoreBonaFide(samples: FloatArray, sampleRate: Int = 16000): AppResult<PadInferenceResult>
    fun release()
}

/**
 * Reflection-safe AASIST PAD engine that checks whether `ai.onnxruntime.OrtEnvironment` is
 * present on the classpath without bundling a conflicting `libonnxruntime.so` next to
 * `sherpa-onnx-1.13.2.aar`.
 *
 * Current runtime reality: `sherpa-onnx-1.13.2.aar` bundles native `libonnxruntime.so` without
 * Java `ai.onnxruntime.*` bindings. Therefore [isBackendAvailable] reports `false` until an
 * ABI-compatible ORT Java binding or native JNI wrapper is linked, and [scoreBonaFide] fails
 * closed with [AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED].
 */
class RuntimeAasistPadEngine(
    private val modelManager: AasistPadModelManager,
    private val bonaFideThreshold: Float = 0.50f
) : NeuralPadEngine {

    override val modelId: String get() = AasistPadModelManager.MODEL_ID

    override val isBackendAvailable: Boolean
        get() = try {
            Class.forName("ai.onnxruntime.OrtEnvironment")
            true
        } catch (_: Throwable) {
            false
        }

    override val isReady: Boolean
        get() = isBackendAvailable && modelManager.isModelDownloaded()

    override fun initialize(): AppResult<Unit> {
        if (!isBackendAvailable) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
                message = "Neural PAD runtime (ai.onnxruntime.OrtEnvironment) is unavailable alongside sherpa-onnx-1.13.2.aar. Refusing to fake neural anti-spoofing."
            )
        }
        if (!modelManager.isModelDownloaded() || !modelManager.validateInstalledModel()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
                message = "AASIST PAD model is not downloaded or failed SHA-256 verification."
            )
        }
        return AppResult.Success(Unit)
    }

    override fun scoreBonaFide(samples: FloatArray, sampleRate: Int): AppResult<PadInferenceResult> {
        val init = initialize()
        if (init is AppResult.Failure) return init
        if (samples.isEmpty() || sampleRate != 16000) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "AASIST PAD requires non-empty 16 kHz mono audio."
            )
        }
        // When an ABI-matched ORT Java runtime is linked, feed padFixed(samples) to the session here.
        return AppResult.Failure(
            code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
            message = "AASIST ONNX session binding is not linked in this build."
        )
    }

    override fun release() {}

    companion object {
        /**
         * Deterministic eval window matching `clovaai/aasist` `pad_fixed()`:
         * takes the first [maxLen] samples or tile-repeats shorter audio to exactly [maxLen].
         */
        fun padFixed(samples: FloatArray, maxLen: Int = AasistPadModelManager.REQUIRED_SAMPLES): FloatArray {
            require(samples.isNotEmpty() && maxLen > 0) { "Input samples and maxLen must be non-empty/positive." }
            if (samples.size >= maxLen) {
                return samples.copyOfRange(0, maxLen)
            }
            val out = FloatArray(maxLen)
            var idx = 0
            while (idx < maxLen) {
                val copyLen = minOf(samples.size, maxLen - idx)
                System.arraycopy(samples, 0, out, idx, copyLen)
                idx += copyLen
            }
            return out
        }

        /**
         * Numerically stable 2-class softmax probability for the bona-fide logit (`logits[1]`).
         */
        fun softmaxBonaFideProbability(spoofLogit: Float, bonaFideLogit: Float): Float {
            val maxLogit = maxOf(spoofLogit, bonaFideLogit).toDouble()
            val expSpoof = exp(spoofLogit.toDouble() - maxLogit)
            val expBona = exp(bonaFideLogit.toDouble() - maxLogit)
            return (expBona / (expSpoof + expBona)).toFloat().coerceIn(0f, 1f)
        }
    }
}

/**
 * Generates short randomized challenge phrases to raise resistance against pre-recorded audio replay.
 */
object ChallengePhraseGenerator {
    private val rng = SecureRandom()
    private val colors = listOf("blue", "silver", "amber", "emerald", "violet", "coral", "crimson", "cobalt")
    private val objects = listOf("river", "lantern", "beacon", "compass", "harbor", "falcon", "summit", "meadow")
    private val digits = listOf("two", "three", "four", "five", "six", "seven", "eight", "nine")

    val vocabularyCount: Int get() = colors.size * objects.size * digits.size

    fun nextPhrase(): String {
        val c = colors[rng.nextInt(colors.size)]
        val o = objects[rng.nextInt(objects.size)]
        val d = digits[rng.nextInt(digits.size)]
        return "$c $o $d"
    }

    /**
     * Generates a new randomized read-aloud prompt distinct from [previous].
     * NOTE: A generated phrase only discourages static audio replay; it is NOT proof of
     * speaker identity and never replaces CAM++ voice verification or BiometricPrompt.
     */
    fun nextDistinctPhrase(previous: String?): String {
        var candidate = nextPhrase()
        var attempts = 0
        while (candidate == previous && attempts < 8) {
            candidate = nextPhrase()
            attempts++
        }
        return candidate
    }
}
