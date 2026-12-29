package com.app.assistant.speech

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import com.app.assistant.config.SpeechConfig
import com.app.assistant.voice.VoiceErrorMapper

class SpeechRecognizerManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val okHttpClient: okhttp3.OkHttpClient = com.app.assistant.viewmodel.MainViewModelFactory.okHttpClient,
) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioRoutingHelper = AudioRoutingHelper(context)
    private val settingsRepository = com.app.assistant.repository.SettingsRepository.getInstance(context)
    private var speechRecognizer: android.speech.SpeechRecognizer? = null
    private var isListening = false
    private val activeSessionSeq = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var deliveredSessionSeq: Long = -1L
    private var audioFocusRequest: android.media.AudioFocusRequest? = null
    @Volatile
    private var hasAudioFocus = false

    var shouldIgnoreUiHidden: () -> Boolean = { false }
    var onBargeInRequested: (() -> Unit)? = null
    var onAudioFocusLost: (() -> Unit)? = null
    var onErrorWithMessage: ((errorCode: Int, message: String) -> Unit)? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isListening) {
                    com.app.assistant.common.RedactingLogger.i(
                        "SpeechRecognizerMgr",
                        "Audio focus lost ($focusChange); stopping active recognition."
                    )
                    stop()
                    onAudioFocusLost?.invoke()
                }
            }
        }
    }

    @Volatile
    private var lastAudioLevelDispatchMs: Long = 0L

    fun isListeningActive(): Boolean = isListening

    private var vad: com.k2fsa.sherpa.onnx.Vad? = null
    private var offlineRecognizer: com.k2fsa.sherpa.onnx.OfflineRecognizer? = null

    private val modelManager = SpeechModelManager(context)
    private var isInHybridTransition = false
    private var hybridPrefixText = ""

    private var activeListener: SpeechListener? = null
    private var isHandsFreeMode = false
    @Volatile
    private var isMicMuted = false

    @Volatile
    var speechStartTimestamp: Long = 0L

    private var audioHygieneProcessor: AudioHygieneProcessor? = null
    private var vadIntelligenceProcessor: VadIntelligenceProcessor? = null
    private var voiceStateMachine: VoiceStateMachine? = null

    @Volatile
    var isTtsSpeaking = false
        set(value) {
            field = value
            voiceStateMachine?.onTtsStateChanged(value)
        }

    private val componentCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                if (!shouldIgnoreUiHidden()) {
                    stop()
                }
            }
        }
        override fun onConfigurationChanged(newConfig: Configuration) {}
        override fun onLowMemory() {}
    }

    init {
        context.registerComponentCallbacks(componentCallbacks)
    }

    interface SpeechListener {
        fun onReadyForSpeech()
        fun onBeginningOfSpeech()
        fun onEndOfSpeech()
        fun onError(errorCode: Int)
        fun onResults(recognizedText: String)
        fun onPartialResults(recognizedText: String)
        fun onAudioLevelChanged(level: Float) {}
    }

    @Synchronized
    private fun initVad() {
        if (vad != null) return
        try {
            if (!modelManager.isModelDownloaded() || !modelManager.validateInstalledModel()) {
                com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "Cannot init VAD: Model files missing or failed SHA-256 check.")
                return
            }

            val sileroConfig = com.k2fsa.sherpa.onnx.SileroVadModelConfig(
                model = modelManager.getVadPath(),
                threshold = 0.5f,
                minSilenceDuration = 0.5f,
                minSpeechDuration = 0.1f,
                windowSize = 512,
                maxSpeechDuration = 10.0f
            )
            val vadConfig = com.k2fsa.sherpa.onnx.VadModelConfig(
                sileroVadModelConfig = sileroConfig,
                sampleRate = 16000,
                numThreads = 4,
                provider = "cpu"
            )
            vad = com.k2fsa.sherpa.onnx.Vad(
                assetManager = null,
                config = vadConfig
            )
            com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Silero VAD] Initialized successfully")
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Failed to initialize VAD from disk", e)
        }
    }

    @Synchronized
    private fun initOfflineRecognizer() {
        if (offlineRecognizer != null) return
        try {
            if (!modelManager.isModelDownloaded() || !modelManager.validateInstalledModel()) {
                com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "Cannot init Parakeet: Model files missing or failed SHA-256 check.")
                return
            }

            val transducerConfig = com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig(
                encoder = modelManager.getEncoderPath(),
                decoder = modelManager.getDecoderPath(),
                joiner = modelManager.getJoinerPath()
            )
            val modelConfig = com.k2fsa.sherpa.onnx.OfflineModelConfig(
                transducer = transducerConfig,
                tokens = modelManager.getTokensPath(),
                modelType = "nemo_transducer",
                numThreads = 2,
                provider = "cpu"
            )
            val recognizerConfig = com.k2fsa.sherpa.onnx.OfflineRecognizerConfig(
                modelConfig = modelConfig,
                featConfig = com.k2fsa.sherpa.onnx.FeatureConfig(
                    sampleRate = 16000,
                    featureDim = 128
                ),
                decodingMethod = "greedy_search"
            )
            offlineRecognizer = com.k2fsa.sherpa.onnx.OfflineRecognizer(
                assetManager = null,
                config = recognizerConfig
            )
            com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Parakeet Recognizer] Initialized successfully")
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Failed to initialize Parakeet from disk", e)
        }
    }

    fun preLoadModelAsync() {
        val mode = settingsRepository.getSttMode()
        if (mode == SttMode.PARAKEET && modelManager.isModelDownloaded()) {
            scope.launch(Dispatchers.IO) {
                initVad()
                initOfflineRecognizer()
            }
        }
    }

    fun startListening(isHandsFree: Boolean = false, listener: SpeechListener) {
        val mode = settingsRepository.getSttMode()
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Listening] Start Listening requested. Hands-free: $isHandsFree, STT Mode: $mode")
        
        isInHybridTransition = false
        hybridPrefixText = ""
        activeListener = listener
        isHandsFreeMode = isHandsFree

        if (isHandsFree) {
            if (modelManager.isModelDownloaded()) {
                startThreeLayerPipeline(isHandsFree = true, listener)
            } else {
                com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "Hands-free requested but model not downloaded. Falling back to Native STT.")
                startNativeListening(listener)
            }
            return
        }

        when (mode) {
            SttMode.NATIVE -> {
                startNativeListening(listener)
            }
            SttMode.PARAKEET -> {
                if (modelManager.isModelDownloaded()) {
                    startThreeLayerPipeline(isHandsFree = false, listener)
                } else {
                    com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "Parakeet selected but not downloaded. Falling back to Native STT.")
                    startNativeListening(listener)
                }
            }
            SttMode.HYBRID -> {
                if (modelManager.isModelDownloaded()) {
                    if (offlineRecognizer != null && vad != null) {
                        startThreeLayerPipeline(isHandsFree = false, listener)
                    } else {
                        startHybridTransitionListening(listener)
                    }
                } else {
                    com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "Hybrid selected but model not downloaded. Using Native STT.")
                    startNativeListening(listener)
                }
            }
            SttMode.API -> {
                if (modelManager.isModelDownloaded()) {
                    startThreeLayerPipeline(isHandsFree = isHandsFree, listener)
                } else {
                    com.app.assistant.common.RedactingLogger.w("SpeechRecognizerManager", "STT API selected but VAD model not downloaded. Falling back to Native STT.")
                    startNativeListening(listener)
                }
            }
        }
    }

    private val stateMachineCallback = object : VoiceStateMachine.StateCallback {
        override fun onTransitionToListening() {
            scope.launch(Dispatchers.Main) {
                isListening = true
                activeListener?.onBeginningOfSpeech()
            }
        }

        override fun onTransitionToProcessing(speechSamples: FloatArray) {
            scope.launch(Dispatchers.Main) {
                isListening = false
                activeListener?.onEndOfSpeech()
            }
            scope.launch(Dispatchers.IO) {
                transcribeAndDeliver(speechSamples)
            }
        }

        override fun onTransitionToBotSpeaking() {
            isListening = false
            vadIntelligenceProcessor?.clear()
        }

        override fun onTransitionToIdle() {
            isListening = false
            stopPipeline()
        }

        override fun stopTtsPlayback() {
            // Notify host TTS manager to stop immediately (state already moved to LISTENING in VoiceStateMachine).
            isTtsSpeaking = false
            scope.launch(Dispatchers.Main) {
                onBargeInRequested?.invoke()
            }
        }

        override fun onMicReady(ready: Boolean) {
            scope.launch(Dispatchers.Main) {
                if (ready) {
                    activeListener?.onReadyForSpeech()
                }
            }
        }
    }

    private fun dispatchError(
        listener: SpeechListener?,
        errorCode: Int,
        customMessage: String? = null
    ) {
        val message = customMessage ?: VoiceErrorMapper.describeSpeechError(errorCode)
        onErrorWithMessage?.invoke(errorCode, message)
        listener?.onError(errorCode)
    }

    private fun startThreeLayerPipeline(isHandsFree: Boolean, listener: SpeechListener) {
        scope.launch {
            try {
                cleanupSpeechRecognizer()
                withContext(Dispatchers.IO) {
                    initVad()
                    val mode = settingsRepository.getSttMode()
                    if (mode == SttMode.PARAKEET || mode == SttMode.HYBRID || mode == SttMode.NATIVE) {
                        initOfflineRecognizer()
                    }

                    val activeVad = vad
                    if (activeVad == null) {
                        com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "VAD is null. Cannot listen.")
                        withContext(Dispatchers.Main) {
                            voiceStateMachine?.onError()
                            dispatchError(
                                listener,
                                SpeechRecognizer.ERROR_CLIENT,
                                "Offline VAD model is not ready. Re-download the speech model in Settings."
                            )
                        }
                        return@withContext
                    }

                    // Stop any existing pipeline before starting a new one
                    stopPipeline()

                    // Initialize the Orchestrator (Layer 3)
                    val stateMachine = VoiceStateMachine(isHandsFree, stateMachineCallback)
                    voiceStateMachine = stateMachine

                    // Initialize the Intelligence Layer (Layer 2)
                    val vadProcessor = VadIntelligenceProcessor(activeVad, object : VadIntelligenceProcessor.VadListener {
                        override fun onSpeechStart() {
                            speechStartTimestamp = System.currentTimeMillis()
                            stateMachine.onSpeechStartDetected()
                        }

                        override fun onSpeechEnd(samples: FloatArray) {
                            stateMachine.onSpeechEndDetected(samples)
                        }
                    })
                    vadIntelligenceProcessor = vadProcessor

                    // Initialize the Audio Hygiene Layer (Layer 1)
                    var audioErrorReported = false
                    val audioProcessor = AudioHygieneProcessor(
                        context = context,
                        scope = scope,
                        isHandsFree = isHandsFree,
                        onError = { errorMsg ->
                            audioErrorReported = true
                            scope.launch(Dispatchers.Main) {
                                voiceStateMachine?.onError()
                                dispatchError(listener, SpeechRecognizer.ERROR_AUDIO, errorMsg)
                            }
                        }
                    ) { floatSamples ->
                        val now = System.currentTimeMillis()
                        if (now - lastAudioLevelDispatchMs >= AUDIO_LEVEL_THROTTLE_MS) {
                            lastAudioLevelDispatchMs = now
                            val rms = calculateRMS(floatSamples)
                            val normalized = (rms / 0.15f).coerceIn(0f, 1f)
                            scope.launch(Dispatchers.Main) {
                                listener.onAudioLevelChanged(normalized)
                            }
                        }
                        // Pass samples directly up to Layer 2
                        vadProcessor.acceptSamples(floatSamples)
                    }
                    audioHygieneProcessor = audioProcessor

                    vadProcessor.clear()
                    if (isMicMuted) {
                        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "Pipeline initialized but mic is muted. Not starting AudioRecord.")
                        stateMachine.onUserStartedListening()
                    } else {
                        if (audioProcessor.start()) {
                            stateMachine.onUserStartedListening()
                        } else if (!audioErrorReported) {
                            withContext(Dispatchers.Main) {
                                voiceStateMachine?.onError()
                                dispatchError(
                                    listener,
                                    SpeechRecognizer.ERROR_AUDIO,
                                    "Microphone unavailable or busy. Please try again."
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Error starting 3-layer pipeline", e)
                withContext(Dispatchers.Main) {
                    voiceStateMachine?.onError()
                    dispatchError(
                        listener,
                        SpeechRecognizer.ERROR_CLIENT,
                        "Could not start voice pipeline: ${e.message ?: "unknown error"}"
                    )
                }
            }
        }
    }

    private suspend fun transcribeAndDeliver(samples: FloatArray) {
        val currentListener = activeListener ?: return
        val mode = settingsRepository.getSttMode()
        var text = ""
        var errorCode: Int? = null
        var errorMessage: String? = null

        try {
            if (mode == SttMode.PARAKEET || mode == SttMode.HYBRID || mode == SttMode.NATIVE) {
                val recognizer = offlineRecognizer
                if (recognizer != null) {
                    val stream = recognizer.createStream()
                    stream.acceptWaveform(samples, 16000)
                    recognizer.decode(stream)
                    text = recognizer.getResult(stream).text.trim()
                    stream.release()
                } else {
                    com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Offline recognizer not initialized")
                    errorCode = SpeechRecognizer.ERROR_CLIENT
                    errorMessage = "Offline Parakeet speech model is not ready. Switch to Native STT or re-download in Settings."
                }
            } else if (mode == SttMode.API) {
                val apiKey = com.app.assistant.config.SpeechConfig.GroqWhisper.getApiKey(settingsRepository)
                if (apiKey.isBlank()) {
                    errorCode = SpeechRecognizer.ERROR_CLIENT
                    errorMessage = "Groq Whisper API key is missing. Add it in AI Provider settings or switch STT mode."
                } else {
                    // Convert float samples back to short samples for WAV encoding
                    val shortSamples = ShortArray(samples.size) {
                        (samples[it] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                    }
                    val wavBytes = getWavBytes(shortSamples, 16000)
                    text = transcribeWithGroq(wavBytes)
                }
            }

            withContext(Dispatchers.Main) {
                when {
                    errorCode != null -> {
                        voiceStateMachine?.onError()
                        dispatchError(currentListener, errorCode, errorMessage)
                    }
                    text.isNotEmpty() -> {
                        currentListener.onResults(text)
                    }
                    else -> {
                        voiceStateMachine?.onError()
                        dispatchError(currentListener, SpeechRecognizer.ERROR_NO_MATCH)
                    }
                }
            }
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Transcription failed", e)
            withContext(Dispatchers.Main) {
                voiceStateMachine?.onError()
                dispatchError(
                    currentListener,
                    SpeechRecognizer.ERROR_SERVER,
                    "Transcription failed: ${e.message ?: "Please try again."}"
                )
            }
        } finally {
            if (!isHandsFreeMode) {
                stop()
            }
        }
    }

    private fun startHybridTransitionListening(listener: SpeechListener) {
        isInHybridTransition = false
        hybridPrefixText = ""
        startNativeListening(listener)

        scope.launch(Dispatchers.IO) {
            initVad()
            initOfflineRecognizer()
        }
    }

    private fun startNativeListening(listener: SpeechListener) {
        try {
            cleanupSpeechRecognizer()
            if (isMicMuted) {
                com.app.assistant.common.RedactingLogger.i("SpeechRecognizerMgr", "startNativeListening skipped: mic muted.")
                return
            }

            val mySession = activeSessionSeq.incrementAndGet()
            requestTransientAudioFocus()
            audioRoutingHelper.activate(preferSpeakerphone = false)

            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = recognizer

            val speechRecognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                private fun isCurrentSession(): Boolean =
                    mySession == activeSessionSeq.get() && mySession != deliveredSessionSeq

                override fun onReadyForSpeech(bundle: Bundle?) {
                    if (!isCurrentSession()) return
                    listener.onReadyForSpeech()
                }

                override fun onBeginningOfSpeech() {
                    if (!isCurrentSession()) return
                    speechStartTimestamp = System.currentTimeMillis()
                    isListening = true
                    if (isTtsSpeaking) {
                        isTtsSpeaking = false
                        onBargeInRequested?.invoke()
                    }
                    listener.onBeginningOfSpeech()
                }

                override fun onRmsChanged(v: Float) {
                    if (!isCurrentSession()) return
                    val now = System.currentTimeMillis()
                    if (now - lastAudioLevelDispatchMs >= AUDIO_LEVEL_THROTTLE_MS) {
                        lastAudioLevelDispatchMs = now
                        val normalized = ((v + 2f) / 12f).coerceIn(0f, 1f)
                        listener.onAudioLevelChanged(normalized)
                    }
                }
                override fun onBufferReceived(bytes: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (!isCurrentSession()) return
                    isListening = false
                    listener.onEndOfSpeech()
                }

                override fun onError(errorCode: Int) {
                    if (!isCurrentSession()) {
                        com.app.assistant.common.RedactingLogger.i(
                            "SpeechRecognizerMgr",
                            "Dropped duplicate/stale onError code=$errorCode session=$mySession."
                        )
                        return
                    }
                    deliveredSessionSeq = mySession
                    isListening = false
                    com.app.assistant.common.RedactingLogger.i(
                        "SpeechRecognizerMgr",
                        "native onError code=$errorCode session=$mySession handsFree=$isHandsFreeMode (mic stopped)."
                    )
                    stopBluetoothSco()
                    dispatchError(listener, errorCode)
                }

                override fun onResults(bundle: Bundle?) {
                    if (!isCurrentSession()) {
                        com.app.assistant.common.RedactingLogger.i(
                            "SpeechRecognizerMgr",
                            "Dropped duplicate/stale onResults session=$mySession."
                        )
                        return
                    }
                    deliveredSessionSeq = mySession
                    isListening = false
                    val recognizedText = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                    val wakeRes = com.app.assistant.voice.WakePhraseDetector.analyze(recognizedText)
                    val wakeLabel = when (wakeRes) {
                        is com.app.assistant.voice.WakePhraseResult.BareWakePhrase -> "bare(${wakeRes.matchMethod})"
                        is com.app.assistant.voice.WakePhraseResult.WakePhraseWithCommand -> "with_cmd(${wakeRes.matchMethod})"
                        is com.app.assistant.voice.WakePhraseResult.NoMatch -> "none"
                    }
                    com.app.assistant.common.RedactingLogger.i(
                        "SpeechRecognizerMgr",
                        "native onResults session=$mySession len=${recognizedText.length} wake=$wakeLabel handsFree=$isHandsFreeMode."
                    )
                    stopBluetoothSco()
                    listener.onResults(recognizedText)
                }

                override fun onPartialResults(bundle: Bundle?) {
                    if (!isCurrentSession()) return
                    val recognizedText = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                    listener.onPartialResults(recognizedText)
                }

                override fun onEvent(i: Int, bundle: Bundle?) {}
            })

            recognizer.startListening(speechRecognizerIntent)
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("SpeechRecognizerManager", "Error starting native speech recognition", e)
            stopBluetoothSco()
            dispatchError(
                listener,
                SpeechRecognizer.ERROR_CLIENT,
                "Speech recognition unavailable on this device."
            )
        }
    }

    private fun requestTransientAudioFocus() {
        if (hasAudioFocus) return
        try {
            val result = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(audioFocusChangeListener)
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                )
            }
            hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.w("SpeechRecognizerMgr", "Audio focus request failed", e)
        }
    }

    private fun abandonTransientAudioFocus() {
        if (!hasAudioFocus) return
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(audioFocusChangeListener)
            }
        } catch (_: Exception) {
        } finally {
            hasAudioFocus = false
        }
    }

    private fun stopBluetoothSco() {
        audioRoutingHelper.release()
        abandonTransientAudioFocus()
    }

    private fun stopPipeline() {
        audioHygieneProcessor?.stop()
        audioHygieneProcessor = null
        
        vadIntelligenceProcessor?.clear()
        vadIntelligenceProcessor = null
        
        voiceStateMachine = null
    }

    @Synchronized
    fun setMicMuted(muted: Boolean) {
        if (isMicMuted == muted) return
        isMicMuted = muted
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "setMicMuted changed to $muted")
        
        if (muted) {
            stopMicAccess()
        } else {
            resumeMicAccess()
        }
    }

    private fun stopMicAccess() {
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "stopMicAccess: making microphone unavailable")
        audioHygieneProcessor?.stop()
        
        speechRecognizer?.let {
            it.stopListening()
            cleanupSpeechRecognizer()
            stopBluetoothSco()
        }
    }

    private fun resumeMicAccess() {
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "resumeMicAccess: resuming microphone access")
        val listener = activeListener ?: return
        
        if (isHandsFreeMode) {
            val audioProcessor = audioHygieneProcessor
            val stateMachine = voiceStateMachine
            if (audioProcessor != null && stateMachine != null) {
                scope.launch(Dispatchers.IO) {
                    if (audioProcessor.start()) {
                        stateMachine.onUserStartedListening()
                    } else {
                        scope.launch(Dispatchers.Main) {
                            stateMachine.onError()
                            dispatchError(
                                listener,
                                SpeechRecognizer.ERROR_AUDIO,
                                "Microphone could not be resumed."
                            )
                        }
                    }
                }
            } else {
                if (modelManager.isModelDownloaded()) {
                    startThreeLayerPipeline(isHandsFree = true, listener)
                } else {
                    startNativeListening(listener)
                }
            }
        }
    }

    fun stop() {
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Listening] Stop Listening requested manually")
        activeSessionSeq.incrementAndGet()
        isListening = false
        voiceStateMachine?.onUserStoppedListening()
        stopPipeline()
        cleanupSpeechRecognizer()
        stopBluetoothSco()
    }

    private fun cleanupSpeechRecognizer() {
        speechRecognizer?.let {
            it.destroy()
            speechRecognizer = null
        }
    }

    fun destroy() {
        com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Listening] destroy() requested")
        context.unregisterComponentCallbacks(componentCallbacks)
        stop()
        
        vad?.let {
            it.release()
            vad = null
            com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Silero VAD] Released/Stopped")
        }
        
        offlineRecognizer?.let {
            it.release()
            offlineRecognizer = null
            com.app.assistant.common.RedactingLogger.i("SpeechRecognizerManager", "[Parakeet Recognizer] Released/Stopped")
        }
    }

    private fun getWavBytes(pcmData: ShortArray, sampleRate: Int): ByteArray {
        val totalAudioLen = pcmData.size * 2
        val totalDataLen = totalAudioLen + 36
        val longSampleRate = sampleRate.toLong()
        val channels = 1
        val byteRate = sampleRate * 2

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (longSampleRate and 0xff).toByte()
        header[25] = ((longSampleRate shr 8) and 0xff).toByte()
        header[26] = ((longSampleRate shr 16) and 0xff).toByte()
        header[27] = ((longSampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = 2
        header[33] = 0
        header[34] = 16
        header[35] = 0
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        val wavBytes = ByteArray(44 + totalAudioLen)
        System.arraycopy(header, 0, wavBytes, 0, 44)

        var offset = 44
        for (sample in pcmData) {
            wavBytes[offset++] = (sample.toInt() and 0xff).toByte()
            wavBytes[offset++] = ((sample.toInt() shr 8) and 0xff).toByte()
        }
        return wavBytes
    }

    private suspend fun transcribeWithGroq(wavBytes: ByteArray): String = withContext(Dispatchers.IO) {
        val requestBody = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("model", com.app.assistant.config.SpeechConfig.GroqWhisper.MODEL)
            .addFormDataPart(
                "file", 
                "speech.wav", 
                wavBytes.toRequestBody("audio/wav".toMediaType())
            )
            .build()

        val apiKey = com.app.assistant.config.SpeechConfig.GroqWhisper.getApiKey(settingsRepository)
        val request = okhttp3.Request.Builder()
            .url(com.app.assistant.config.SpeechConfig.GroqWhisper.BASE_URL)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(requestBody)
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Unsuccessful response from Groq: ${response.code} - ${response.message}")
            }
            val bodyStr = response.body?.string() ?: ""
            val jsonElement = kotlinx.serialization.json.Json.parseToJsonElement(bodyStr)
            jsonElement.jsonObject["text"]?.jsonPrimitive?.content ?: ""
        }
    }

    private fun calculateRMS(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0f
        for (sample in samples) {
            sum += sample * sample
        }
        return kotlin.math.sqrt(sum / samples.size)
    }

    companion object {
        private const val AUDIO_LEVEL_THROTTLE_MS = 60L
    }
}
