package com.app.assistant.voice

import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/**
 * On-device "Hey Bubbly" wake-word engine powered by Sherpa-ONNX [KeywordSpotter].
 * Fails closed if the validated model files are missing or native initialization fails.
 */
class SherpaKeywordSpotterEngine(
    private val modelManager: WakeWordModelManager,
    private val keywordsScore: Float = 1.5f,
    private val keywordsThreshold: Float = 0.25f,
    private val numThreads: Int = 2
) : WakeWordEngine {

    private var keywordSpotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private var lastTriggerTimeMs: Long = 0L

    override val isReady: Boolean
        get() = keywordSpotter != null && stream != null

    @Synchronized
    override fun initialize(): AppResult<Unit> {
        if (isReady) return AppResult.Success(Unit)

        if (!modelManager.isModelDownloaded() || !modelManager.validateInstalledModel()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
                message = "Wake-word model is not installed or failed SHA-256 validation."
            )
        }

        return try {
            val transducer = OnlineTransducerModelConfig(
                encoder = modelManager.getEncoderPath(),
                decoder = modelManager.getDecoderPath(),
                joiner = modelManager.getJoinerPath()
            )
            val modelConfig = OnlineModelConfig(
                transducer = transducer,
                tokens = modelManager.getTokensPath(),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = "zipformer2"
            )
            val featureConfig = FeatureConfig(
                sampleRate = SAMPLE_RATE,
                featureDim = FEATURE_DIM,
                dither = 0f
            )
            val kwsConfig = KeywordSpotterConfig(
                featConfig = featureConfig,
                modelConfig = modelConfig,
                maxActivePaths = 4,
                keywordsFile = modelManager.getKeywordsPath(),
                keywordsScore = keywordsScore,
                keywordsThreshold = keywordsThreshold,
                numTrailingBlanks = 2
            )

            val spotter = KeywordSpotter(assetManager = null, config = kwsConfig)
            val createdStream = spotter.createStream("")
            keywordSpotter = spotter
            stream = createdStream
            RedactingLogger.i(TAG, "Sherpa KeywordSpotter initialized successfully.")
            AppResult.Success(Unit)
        } catch (e: Throwable) {
            release()
            RedactingLogger.e(TAG, "Failed to initialize Sherpa KeywordSpotter", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Failed to initialize wake-word engine: ${e.message ?: "unknown error"}",
                cause = e
            )
        }
    }

    @Synchronized
    override fun acceptSamples(samples: FloatArray, sampleRate: Int): WakeWordDetectionEvent? {
        val spotter = keywordSpotter ?: return null
        val activeStream = stream ?: return null
        if (samples.isEmpty()) return null

        return try {
            activeStream.acceptWaveform(samples, sampleRate)
            while (spotter.isReady(activeStream)) {
                spotter.decode(activeStream)
            }
            val result = spotter.getResult(activeStream)
            val keyword = result.keyword.trim()
            if (keyword.isNotEmpty()) {
                spotter.reset(activeStream)
                val now = System.currentTimeMillis()
                if (now - lastTriggerTimeMs >= TRIGGER_DEBOUNCE_MS) {
                    lastTriggerTimeMs = now
                    WakeWordDetectionEvent(keyword = keyword, timestampMs = now)
                } else {
                    null
                }
            } else {
                null
            }
        } catch (e: Throwable) {
            RedactingLogger.e(TAG, "Error decoding wake-word audio chunk", e)
            null
        }
    }

    @Synchronized
    override fun reset() {
        try {
            val spotter = keywordSpotter
            val activeStream = stream
            if (spotter != null && activeStream != null) {
                spotter.reset(activeStream)
            }
        } catch (e: Throwable) {
            RedactingLogger.w(TAG, "Error resetting KeywordSpotter stream", e)
        }
    }

    @Synchronized
    override fun release() {
        try {
            stream?.release()
        } catch (_: Throwable) {
        } finally {
            stream = null
        }
        try {
            keywordSpotter?.release()
        } catch (_: Throwable) {
        } finally {
            keywordSpotter = null
        }
    }

    companion object {
        private const val TAG = "SherpaKwsEngine"
        private const val SAMPLE_RATE = 16000
        private const val FEATURE_DIM = 80
        private const val TRIGGER_DEBOUNCE_MS = 1800L
    }
}
