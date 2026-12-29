package com.app.assistant.security

import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig

/**
 * Replaceable on-device speaker verification embedding extractor.
 */
interface SpeakerEmbeddingEngine {
    val modelId: String
    val isReady: Boolean
    val embeddingDim: Int

    fun initialize(): AppResult<Unit>
    fun extractEmbedding(samples: FloatArray, sampleRate: Int = 16000): AppResult<FloatArray>
    fun release()
}

/**
 * On-device Sherpa-ONNX speaker embedding extractor backed by [SpeakerEmbeddingExtractor]
 * and the SHA-256 verified 3D-Speaker CAM++ VoxCeleb ONNX model.
 * Fails closed if the model is missing, fails integrity validation, or native extraction fails.
 */
class SherpaSpeakerEmbeddingEngine(
    private val modelManager: SpeakerModelManager,
    private val numThreads: Int = 2
) : SpeakerEmbeddingEngine {

    private var extractor: SpeakerEmbeddingExtractor? = null

    override val modelId: String
        get() = modelManager.getModelId()

    override val isReady: Boolean
        get() = extractor != null

    override val embeddingDim: Int
        get() = extractor?.dim() ?: 0

    @Synchronized
    override fun initialize(): AppResult<Unit> {
        if (extractor != null) return AppResult.Success(Unit)

        if (!modelManager.isModelDownloaded() || !modelManager.validateInstalledModel()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
                message = "Speaker verification model is not installed or failed SHA-256 verification."
            )
        }

        return try {
            val config = SpeakerEmbeddingExtractorConfig(
                model = modelManager.getModelPath(),
                numThreads = numThreads,
                debug = false,
                provider = "cpu"
            )
            val created = SpeakerEmbeddingExtractor(assetManager = null, config = config)
            extractor = created
            RedactingLogger.i(TAG, "SpeakerEmbeddingExtractor initialized (dim=${created.dim()}).")
            AppResult.Success(Unit)
        } catch (e: Throwable) {
            release()
            RedactingLogger.e(TAG, "Failed to initialize SpeakerEmbeddingExtractor", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
                message = "Unable to load speaker verification model: ${e.message ?: "native error"}",
                cause = e
            )
        }
    }

    @Synchronized
    override fun extractEmbedding(samples: FloatArray, sampleRate: Int): AppResult<FloatArray> {
        val activeExtractor = extractor ?: when (val init = initialize()) {
            is AppResult.Success -> extractor
            is AppResult.Failure -> return init
        } ?: return AppResult.Failure(
            code = AppResult.ErrorCode.VOICE_AUTH_NOT_CONFIGURED,
            message = "Speaker verification engine is not initialized."
        )

        if (samples.isEmpty()) {
            return AppResult.Failure(
                code = AppResult.ErrorCode.INVALID_INPUT,
                message = "Cannot extract speaker embedding from empty audio."
            )
        }

        val stream = activeExtractor.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            stream.inputFinished()
            if (!activeExtractor.isReady(stream)) {
                return AppResult.Failure(
                    code = AppResult.ErrorCode.INVALID_INPUT,
                    message = "Audio sample is too short for speaker verification. Please speak longer."
                )
            }
            val rawEmbedding = activeExtractor.compute(stream)
            if (rawEmbedding.isEmpty()) {
                return AppResult.Failure(
                    code = AppResult.ErrorCode.UNKNOWN,
                    message = "Speaker model returned an empty embedding."
                )
            }
            AppResult.Success(SpeakerEmbeddingUtils.l2Normalize(rawEmbedding))
        } catch (e: Throwable) {
            RedactingLogger.e(TAG, "Speaker embedding extraction failed", e)
            AppResult.Failure(
                code = AppResult.ErrorCode.UNKNOWN,
                message = "Speaker verification inference failed: ${e.message ?: "unknown error"}",
                cause = e
            )
        } finally {
            try {
                stream.release()
            } catch (_: Throwable) {
            }
        }
    }

    @Synchronized
    override fun release() {
        try {
            extractor?.release()
        } catch (_: Throwable) {
        } finally {
            extractor = null
        }
    }

    companion object {
        private const val TAG = "SherpaSpeakerEngine"
    }
}
