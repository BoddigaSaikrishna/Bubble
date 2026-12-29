package com.app.assistant.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.app.assistant.common.AppResult
import com.app.assistant.common.RedactingLogger
import com.app.assistant.domain.VoiceAuthDecision
import com.app.assistant.domain.VoiceEnrollmentSampleUi
import com.app.assistant.domain.VoiceEnrollmentUiState
import com.app.assistant.repository.SettingsRepository
import com.app.assistant.security.EncryptedVoiceProfileStore
import com.app.assistant.security.SettingsVoiceAuthStateStore
import com.app.assistant.security.SherpaSpeakerEmbeddingEngine
import com.app.assistant.security.SpeakerEmbeddingUtils
import com.app.assistant.security.SpeakerModelManager
import com.app.assistant.security.StoredVoiceProfile
import com.app.assistant.security.VoiceAuthManager
import com.app.assistant.security.VoiceQualityAndSpoofAnalyzer
import com.app.assistant.speech.AudioHygieneProcessor
import com.app.assistant.voice.WakeWordForegroundService
import com.app.assistant.voice.WakeWordServiceState
import com.app.assistant.voice.WakeWordState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Collections

/**
 * Coordinates speaker verification model downloads, guided 5–8 sample owner voice enrollment,
 * Keystore-encrypted centroid template storage, and live owner verification self-tests.
 *
 * Privacy guarantee: raw PCM samples exist only transiently in RAM during quality/embedding
 * computation and are immediately discarded. Only the encrypted centroid embedding is persisted.
 */
class VoiceEnrollmentViewModel(
    application: Application,
    private val settingsRepository: SettingsRepository,
    private val okHttpClient: OkHttpClient
) : AndroidViewModel(application) {

    private val securityRuntime = com.app.assistant.security.SecurityRuntime.getInstance(application)
    private val modelManager = securityRuntime.speakerModelManager
    private val embeddingEngine = securityRuntime.embeddingEngine
    private val profileStore = securityRuntime.profileStore
    private val stateStore = securityRuntime.authStateStore
    private val voiceAuthManager = securityRuntime.voiceAuthManager

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<VoiceEnrollmentUiState> = _uiState.asStateFlow()

    private val _lastVerificationDecision = MutableStateFlow<VoiceAuthDecision?>(null)
    val lastVerificationDecision: StateFlow<VoiceAuthDecision?> = _lastVerificationDecision.asStateFlow()

    private val _isTestingVoice = MutableStateFlow(false)
    val isTestingVoice: StateFlow<Boolean> = _isTestingVoice.asStateFlow()

    private val _lockoutRemainingSeconds = MutableStateFlow(voiceAuthManager.getRemainingLockoutSeconds())
    val lockoutRemainingSeconds: StateFlow<Long> = _lockoutRemainingSeconds.asStateFlow()

    private val _modelValidationMessage = MutableStateFlow<String?>(null)
    val modelValidationMessage: StateFlow<String?> = _modelValidationMessage.asStateFlow()

    // Ephemeral in-RAM session embeddings — cleared as soon as enrollment completes or ViewModel clears.
    private val sessionEmbeddings = mutableMapOf<Int, FloatArray>()

    // Active capture state
    private var audioProcessor: AudioHygieneProcessor? = null
    private var autoStopJob: Job? = null
    private var lockoutTickerJob: Job? = null
    private val capturedChunks: MutableList<FloatArray> = Collections.synchronizedList(mutableListOf())
    private var pausedWakeWordForCapture = false
    private var lastAmpDispatchMs = 0L

    private fun buildInitialState(): VoiceEnrollmentUiState {
        val modelInstalled = modelManager.isModelDownloaded()
        val hasProfile = profileStore.hasProfile() && settingsRepository.isVoiceProfileEnrolled()
        return VoiceEnrollmentUiState(
            isSpeakerModelInstalled = modelInstalled,
            targetSampleCount = 6,
            samples = VoiceEnrollmentUiState.defaultEnrollmentSamples(6),
            isEnrolled = hasProfile,
            enrolledAtTimestamp = if (hasProfile) settingsRepository.getVoiceProfileEnrolledAt() else null
        )
    }

    fun refreshStatus() {
        val modelInstalled = modelManager.isModelDownloaded()
        val hasProfile = profileStore.hasProfile() && settingsRepository.isVoiceProfileEnrolled()
        _uiState.update { state ->
            state.copy(
                isSpeakerModelInstalled = modelInstalled,
                isEnrolled = hasProfile,
                enrolledAtTimestamp = if (hasProfile) settingsRepository.getVoiceProfileEnrolledAt() else null
            )
        }
        refreshLockoutTicker()
    }

    fun startSpeakerModelDownload() {
        _modelValidationMessage.value = null
        _uiState.update {
            it.copy(
                isModelDownloading = true,
                modelDownloadProgress = 0f,
                modelDownloadError = null,
                lastErrorMessage = null
            )
        }
        viewModelScope.launch {
            modelManager.downloadModel(
                client = okHttpClient,
                onProgress = { downloaded, total ->
                    val progress = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    _uiState.update { it.copy(modelDownloadProgress = progress) }
                },
                onComplete = { success, errorMsg ->
                    viewModelScope.launch {
                        if (success) {
                            _uiState.update {
                                it.copy(
                                    isSpeakerModelInstalled = true,
                                    isModelDownloading = false,
                                    modelDownloadProgress = 1f,
                                    modelDownloadError = null,
                                    lastStatusMessage = "Speaker verification model downloaded and SHA-256 verified."
                                )
                            }
                            _modelValidationMessage.value = "SHA-256 verified against official k2-fsa/sherpa-onnx release."
                        } else {
                            _uiState.update {
                                it.copy(
                                    isSpeakerModelInstalled = modelManager.isModelDownloaded(),
                                    isModelDownloading = false,
                                    modelDownloadError = errorMsg ?: "Speaker model download failed."
                                )
                            }
                        }
                    }
                }
            )
        }
    }

    fun cancelSpeakerModelDownload() {
        modelManager.cancelDownload()
        _uiState.update {
            it.copy(
                isModelDownloading = false,
                modelDownloadProgress = 0f,
                lastStatusMessage = "Speaker model download cancelled."
            )
        }
    }

    fun verifySpeakerModelIntegrity() {
        viewModelScope.launch(Dispatchers.IO) {
            val valid = modelManager.validateInstalledModel()
            if (!valid) {
                embeddingEngine.release()
            }
            _uiState.update {
                it.copy(
                    isSpeakerModelInstalled = valid,
                    lastErrorMessage = if (valid) null else "Speaker model failed SHA-256 check. Delete and re-download."
                )
            }
            _modelValidationMessage.value = if (valid) {
                "SHA-256 verified — ${SpeakerModelManager.MODEL_FILE_NAME} is authentic."
            } else {
                "Integrity check failed. Please re-download the speaker model."
            }
        }
    }

    fun deleteSpeakerModel() {
        stopAnyActiveCapture()
        viewModelScope.launch(Dispatchers.IO) {
            embeddingEngine.release()
            modelManager.deleteLocalModel()
            securityRuntime.authorizationEngine.revokeAllGrants("Speaker verification model deleted.")
            clearSessionEmbeddings()
            _modelValidationMessage.value = null
            _lastVerificationDecision.value = null
            _uiState.update {
                it.copy(
                    isSpeakerModelInstalled = false,
                    isModelDownloading = false,
                    modelDownloadProgress = 0f,
                    modelDownloadError = null,
                    samples = VoiceEnrollmentUiState.defaultEnrollmentSamples(it.targetSampleCount),
                    lastStatusMessage = "Speaker model removed. Sensitive voice auth is now disabled (fail-closed)."
                )
            }
        }
    }

    fun setTargetSampleCount(count: Int) {
        if (_uiState.value.isRecordingSample || _isTestingVoice.value) return
        val clamped = count.coerceIn(5, 8)
        clearSessionEmbeddings()
        _uiState.update {
            it.copy(
                targetSampleCount = clamped,
                samples = VoiceEnrollmentUiState.defaultEnrollmentSamples(clamped),
                activeSampleIndex = 0,
                lastErrorMessage = null
            )
        }
    }

    fun startRecordingSample(sampleIndex: Int) {
        val current = _uiState.value
        if (!current.isSpeakerModelInstalled) {
            _uiState.update { it.copy(lastErrorMessage = "Download the speaker model first.") }
            return
        }
        if (current.isRecordingSample || _isTestingVoice.value) return
        if (sampleIndex !in current.samples.indices) return
        if (current.isEnrolled && voiceAuthManager.getRemainingLockoutSeconds() > 0L) {
            refreshLockoutTicker()
            _uiState.update {
                it.copy(lastErrorMessage = "Security cooldown active. Wait before re-enrolling your voice profile.")
            }
            return
        }

        beginAudioCapture(
            onReady = {
                _uiState.update {
                    it.copy(
                        isRecordingSample = true,
                        activeSampleIndex = sampleIndex,
                        liveAmplitude = 0f,
                        lastErrorMessage = null,
                        lastStatusMessage = "Recording sample ${sampleIndex + 1}... read the phrase clearly."
                    )
                }
            },
            onAutoStop = { stopRecordingSampleAndEvaluate() }
        )
    }

    fun stopRecordingSampleAndEvaluate() {
        val state = _uiState.value
        if (!state.isRecordingSample) return
        val sampleIndex = state.activeSampleIndex
        val samples = finishAudioCaptureAndFlatten()

        _uiState.update {
            it.copy(
                isRecordingSample = false,
                liveAmplitude = 0f,
                lastStatusMessage = "Checking audio quality & extracting speaker embedding..."
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val quality = VoiceQualityAndSpoofAnalyzer.analyzeQuality(samples, SAMPLE_RATE)
                if (!quality.isAcceptable) {
                    updateSampleUi(sampleIndex) {
                        it.copy(
                            isCaptured = false,
                            durationMs = quality.durationMs,
                            qualityScore = 0.1f,
                            qualityFeedback = quality.rejectionReason ?: "Low quality — please re-record."
                        )
                    }
                    _uiState.update { it.copy(lastErrorMessage = quality.rejectionReason, lastStatusMessage = null) }
                    return@launch
                }

                val policy = settingsRepository.getSecurityPolicy()
                if (policy.antiSpoofEnabled) {
                    val spoof = VoiceQualityAndSpoofAnalyzer.analyzeSpoofAndReplay(
                        samples = samples,
                        sampleRate = SAMPLE_RATE,
                        sensitivity = policy.antiSpoofSensitivity
                    )
                    if (!spoof.passed) {
                        updateSampleUi(sampleIndex) {
                            it.copy(
                                isCaptured = false,
                                durationMs = quality.durationMs,
                                qualityScore = spoof.livenessScore,
                                qualityFeedback = spoof.reason ?: "Liveness check failed — speak live."
                            )
                        }
                        _uiState.update { it.copy(lastErrorMessage = spoof.reason, lastStatusMessage = null) }
                        return@launch
                    }
                }

                when (val result = embeddingEngine.extractEmbedding(samples, SAMPLE_RATE)) {
                    is AppResult.Success -> {
                        val emb = result.data
                        val normalizedScore = computeReadableQualityScore(quality.estimatedSnrDb, quality.clippingRatio)
                        // Check consistency against previously captured enrollment samples in this session
                        val existing = sessionEmbeddings.filterKeys { it != sampleIndex }.values.toList()
                        if (existing.isNotEmpty()) {
                            val currentCentroid = SpeakerEmbeddingUtils.averageAndNormalize(existing)
                            val matchWithSelf = SpeakerEmbeddingUtils.cosineSimilarity(emb, currentCentroid)
                            if (matchWithSelf < MIN_ENROLLMENT_CONSISTENCY) {
                                updateSampleUi(sampleIndex) {
                                    it.copy(
                                        isCaptured = false,
                                        durationMs = quality.durationMs,
                                        qualityScore = normalizedScore,
                                        qualityFeedback = "Sample differed too much from earlier recordings (${(matchWithSelf * 100).toInt()}%). Please re-record clearly in the same voice."
                                    )
                                }
                                _uiState.update {
                                    it.copy(
                                        lastErrorMessage = "Sample ${sampleIndex + 1} did not match earlier samples. Ensure only the owner speaks.",
                                        lastStatusMessage = null
                                    )
                                }
                                return@launch
                            }
                        }

                        sessionEmbeddings[sampleIndex] = emb
                        updateSampleUi(sampleIndex) {
                            it.copy(
                                isCaptured = true,
                                durationMs = quality.durationMs,
                                qualityScore = normalizedScore,
                                qualityFeedback = "Accepted (${quality.durationMs / 1000f}s · est. SNR ${quality.estimatedSnrDb.toInt()} dB)"
                            )
                        }
                        val nextIdx = _uiState.value.samples.indexOfFirst { !it.isCaptured }.takeIf { it >= 0 } ?: sampleIndex
                        _uiState.update {
                            it.copy(
                                activeSampleIndex = nextIdx,
                                lastErrorMessage = null,
                                lastStatusMessage = "Sample ${sampleIndex + 1} accepted. Raw audio discarded from memory."
                            )
                        }
                    }
                    is AppResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                lastErrorMessage = result.message,
                                lastStatusMessage = null
                            )
                        }
                    }
                }
            } finally {
                // Zero out transient PCM audio buffer promptly
                samples.fill(0f)
            }
        }
    }

    fun completeEnrollment() {
        val current = _uiState.value
        if (!current.isSpeakerModelInstalled) {
            _uiState.update { it.copy(lastErrorMessage = "Speaker verification model is not installed.") }
            return
        }
        if (current.isEnrolled && voiceAuthManager.getRemainingLockoutSeconds() > 0L) {
            refreshLockoutTicker()
            _uiState.update { it.copy(lastErrorMessage = "Cannot overwrite voice profile during active cooldown.") }
            return
        }
        val embeddings = sessionEmbeddings.values.toList()
        if (embeddings.size < MIN_ENROLLMENT_SAMPLES) {
            _uiState.update {
                it.copy(lastErrorMessage = "Capture at least $MIN_ENROLLMENT_SAMPLES valid voice samples before saving.")
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val looScores = SpeakerEmbeddingUtils.leaveOneOutSimilarities(embeddings)
                val avgConsistency = looScores.average().toFloat()
                if (avgConsistency < MIN_ENROLLMENT_CONSISTENCY) {
                    _uiState.update {
                        it.copy(
                            lastErrorMessage = "Enrollment samples were inconsistent (avg ${(avgConsistency * 100).toInt()}%). Re-record in a quieter environment."
                        )
                    }
                    return@launch
                }

                val centroid = SpeakerEmbeddingUtils.averageAndNormalize(embeddings)
                val now = System.currentTimeMillis()
                val profile = StoredVoiceProfile(
                    modelId = modelManager.getModelId(),
                    embeddingDim = centroid.size,
                    centroidEmbedding = centroid,
                    sampleCount = embeddings.size,
                    enrolledAtMs = now,
                    intraSampleSimilarityAvg = avgConsistency
                )
                profileStore.saveProfile(profile)
                voiceAuthManager.clearReplayHistory()
                securityRuntime.authorizationEngine.revokeAllGrants("Owner voice profile updated.")
                clearSessionEmbeddings()
                _lastVerificationDecision.value = null

                _uiState.update {
                    it.copy(
                        isEnrolled = true,
                        enrolledAtTimestamp = now,
                        samples = VoiceEnrollmentUiState.defaultEnrollmentSamples(it.targetSampleCount),
                        lastErrorMessage = null,
                        lastStatusMessage = "Owner voice profile encrypted with Android Keystore AES-256-GCM (${embeddings.size} samples, ${(avgConsistency * 100).toInt()}% consistency)."
                    )
                }
            } catch (e: Exception) {
                RedactingLogger.e(TAG, "Failed to save encrypted owner voice profile", e)
                _uiState.update {
                    it.copy(
                        lastErrorMessage = "Failed to encrypt and save voice profile: ${e.message ?: "Keystore error"}"
                    )
                }
            }
        }
    }

    fun startVerificationTest() {
        val current = _uiState.value
        if (current.isRecordingSample || _isTestingVoice.value) return
        if (voiceAuthManager.getRemainingLockoutSeconds() > 0L) {
            refreshLockoutTicker()
            _lastVerificationDecision.value = VoiceAuthDecision.LockedOut(
                cooldownRemainingSeconds = voiceAuthManager.getRemainingLockoutSeconds(),
                failedAttempts = stateStore.getFailedAttempts()
            )
            return
        }
        _lastVerificationDecision.value = null
        beginAudioCapture(
            onReady = {
                _isTestingVoice.value = true
                _uiState.update {
                    it.copy(
                        liveAmplitude = 0f,
                        lastErrorMessage = null,
                        lastStatusMessage = "Speak a short phrase to test owner voice verification..."
                    )
                }
            },
            onAutoStop = { stopVerificationTestAndEvaluate() }
        )
    }

    fun stopVerificationTestAndEvaluate() {
        if (!_isTestingVoice.value) return
        val samples = finishAudioCaptureAndFlatten()
        _isTestingVoice.value = false
        _uiState.update {
            it.copy(
                liveAmplitude = 0f,
                lastStatusMessage = "Verifying speaker embedding against encrypted owner profile..."
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val decision = voiceAuthManager.verifyOwnerVoice(samples, SAMPLE_RATE)
                _lastVerificationDecision.value = decision
                refreshLockoutTicker()
                _uiState.update {
                    it.copy(
                        lastStatusMessage = when (decision) {
                            is VoiceAuthDecision.VerifiedOwner ->
                                "Owner verified (${(decision.similarityScore * 100).toInt()}% match)."
                            else -> null
                        },
                        lastErrorMessage = when (decision) {
                            is VoiceAuthDecision.VerifiedOwner -> null
                            is VoiceAuthDecision.RejectedSpeaker ->
                                "Unauthorized speaker rejected (${(decision.similarityScore * 100).toInt()}% < ${(decision.thresholdUsed * 100).toInt()}%)."
                            is VoiceAuthDecision.RejectedLowQuality -> decision.qualityReport.rejectionReason
                            is VoiceAuthDecision.RejectedSpoofOrReplay -> decision.spoofReport.reason
                            is VoiceAuthDecision.LockedOut ->
                                "Locked out for ${decision.cooldownRemainingSeconds}s after ${decision.failedAttempts} failed attempts."
                            is VoiceAuthDecision.NotConfigured -> decision.reason
                        }
                    )
                }
            } finally {
                samples.fill(0f)
            }
        }
    }

    fun deleteVoiceProfile() {
        stopAnyActiveCapture()
        viewModelScope.launch(Dispatchers.IO) {
            securityRuntime.wipeVoiceProfile()
            clearSessionEmbeddings()
            _lastVerificationDecision.value = null
            _uiState.update {
                it.copy(
                    isEnrolled = false,
                    enrolledAtTimestamp = null,
                    samples = VoiceEnrollmentUiState.defaultEnrollmentSamples(it.targetSampleCount),
                    lastErrorMessage = null,
                    lastStatusMessage = "Owner voice profile wiped. Sensitive commands fail closed until re-enrolled."
                )
            }
        }
    }

    private fun beginAudioCapture(
        onReady: () -> Unit,
        onAutoStop: () -> Unit
    ) {
        stopAnyActiveCapture()
        capturedChunks.clear()

        val wwState = WakeWordServiceState.state.value
        if (wwState == WakeWordState.LISTENING ||
            wwState == WakeWordState.STARTING ||
            wwState == WakeWordState.TRIGGERED
        ) {
            pausedWakeWordForCapture = true
            WakeWordForegroundService.sendAction(getApplication(), WakeWordForegroundService.ACTION_PAUSE)
        } else {
            pausedWakeWordForCapture = false
        }

        val processor = AudioHygieneProcessor(
            context = getApplication(),
            scope = viewModelScope,
            isHandsFree = true,
            useVoiceCommunicationRouting = false,
            onError = { errorMsg ->
                viewModelScope.launch(Dispatchers.Main) {
                    stopAnyActiveCapture()
                    _uiState.update {
                        it.copy(
                            isRecordingSample = false,
                            liveAmplitude = 0f,
                            lastErrorMessage = errorMsg,
                            lastStatusMessage = null
                        )
                    }
                    _isTestingVoice.value = false
                }
            },
            onSamplesReady = { chunk ->
                capturedChunks.add(chunk.copyOf())
                val now = System.currentTimeMillis()
                if (now - lastAmpDispatchMs >= 60L) {
                    lastAmpDispatchMs = now
                    var sumSq = 0.0
                    for (s in chunk) sumSq += s * s
                    val rms = kotlin.math.sqrt(sumSq / chunk.size.coerceAtLeast(1)).toFloat()
                    val normalized = (rms / 0.16f).coerceIn(0f, 1f)
                    _uiState.update { it.copy(liveAmplitude = normalized) }
                }
            }
        )
        audioProcessor = processor

        if (processor.start()) {
            onReady()
            autoStopJob = viewModelScope.launch {
                delay(MAX_SAMPLE_CAPTURE_MS)
                onAutoStop()
            }
        } else {
            audioProcessor = null
            resumeWakeWordIfWePausedIt()
        }
    }

    private fun finishAudioCaptureAndFlatten(): FloatArray {
        autoStopJob?.cancel()
        autoStopJob = null
        audioProcessor?.stop()
        audioProcessor = null
        resumeWakeWordIfWePausedIt()

        val snapshot: List<FloatArray>
        synchronized(capturedChunks) {
            snapshot = capturedChunks.toList()
            capturedChunks.clear()
        }
        val total = snapshot.sumOf { it.size }
        val flattened = FloatArray(total)
        var offset = 0
        for (chunk in snapshot) {
            System.arraycopy(chunk, 0, flattened, offset, chunk.size)
            offset += chunk.size
            chunk.fill(0f)
        }
        return flattened
    }

    private fun stopAnyActiveCapture() {
        autoStopJob?.cancel()
        autoStopJob = null
        audioProcessor?.stop()
        audioProcessor = null
        synchronized(capturedChunks) {
            capturedChunks.forEach { it.fill(0f) }
            capturedChunks.clear()
        }
        resumeWakeWordIfWePausedIt()
    }

    private fun resumeWakeWordIfWePausedIt() {
        if (!pausedWakeWordForCapture) return
        pausedWakeWordForCapture = false
        if (settingsRepository.isWakeWordEnabled()) {
            WakeWordForegroundService.sendAction(getApplication(), WakeWordForegroundService.ACTION_RESUME)
        }
    }

    private fun updateSampleUi(index: Int, transform: (VoiceEnrollmentSampleUi) -> VoiceEnrollmentSampleUi) {
        _uiState.update { state ->
            val updated = state.samples.mapIndexed { i, item ->
                if (i == index) transform(item) else item
            }
            state.copy(samples = updated)
        }
    }

    private fun clearSessionEmbeddings() {
        sessionEmbeddings.values.forEach { it.fill(0f) }
        sessionEmbeddings.clear()
    }

    private fun computeReadableQualityScore(snrDb: Float, clippingRatio: Float): Float {
        val snrPart = (snrDb / 28f).coerceIn(0f, 1f)
        val clipPenalty = (clippingRatio / 0.05f).coerceIn(0f, 1f) * 0.4f
        return (snrPart - clipPenalty).coerceIn(0f, 1f)
    }

    private fun refreshLockoutTicker() {
        val remaining = voiceAuthManager.getRemainingLockoutSeconds()
        _lockoutRemainingSeconds.value = remaining
        if (remaining > 0L && lockoutTickerJob?.isActive != true) {
            lockoutTickerJob = viewModelScope.launch {
                while (true) {
                    val left = voiceAuthManager.getRemainingLockoutSeconds()
                    _lockoutRemainingSeconds.value = left
                    if (left <= 0L) break
                    delay(1000L)
                }
            }
        }
    }

    override fun onCleared() {
        stopAnyActiveCapture()
        lockoutTickerJob?.cancel()
        clearSessionEmbeddings()
        // Shared embeddingEngine lives in SecurityRuntime; do not release while MainViewModel may use it.
        super.onCleared()
    }

    companion object {
        private const val TAG = "VoiceEnrollmentVM"
        private const val SAMPLE_RATE = 16000
        private const val MAX_SAMPLE_CAPTURE_MS = 4500L
        private const val MIN_ENROLLMENT_SAMPLES = 5
        private const val MIN_ENROLLMENT_CONSISTENCY = 0.45f
    }
}

class VoiceEnrollmentViewModelFactory(
    private val application: Application,
    private val settingsRepository: SettingsRepository,
    private val okHttpClient: OkHttpClient
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(VoiceEnrollmentViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return VoiceEnrollmentViewModel(application, settingsRepository, okHttpClient) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
