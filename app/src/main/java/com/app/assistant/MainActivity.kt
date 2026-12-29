package com.app.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Vibrator
import android.os.VibrationEffect
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.app.assistant.presentation.navigation.BubblyAppRoot
import com.app.assistant.viewmodel.MainViewModel
import com.app.assistant.viewmodel.MainViewModelFactory
import com.app.assistant.viewmodel.SettingsViewModel
import com.app.assistant.viewmodel.SettingsViewModelFactory
import com.app.assistant.viewmodel.UIEvent
import com.app.assistant.viewmodel.onBiometricOutcome
import com.app.assistant.viewmodel.onLocationFailed
import com.app.assistant.viewmodel.onLocationReceived
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.LocationSettingsResponse
import com.google.android.gms.location.Priority
import com.google.android.gms.location.SettingsClient
import com.google.android.gms.tasks.Task
import com.app.assistant.voice.VoiceErrorMapper
import com.app.assistant.voice.WakeWordForegroundService
import com.app.assistant.voice.WakeWordServiceState
import com.app.assistant.voice.WakeWordState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : FragmentActivity() {
    private val viewModel: MainViewModel by viewModels {
        MainViewModelFactory(application, intent.getBooleanExtra("speak", false))
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        SettingsViewModelFactory(
            com.app.assistant.repository.SettingsRepository.getInstance(application),
            com.app.assistant.viewmodel.MainViewModelFactory.okHttpClient,
            com.app.assistant.viewmodel.MainViewModelFactory.customConfigHttpClient
        )
    }

    private val voiceEnrollmentViewModel: com.app.assistant.viewmodel.VoiceEnrollmentViewModel by viewModels {
        com.app.assistant.viewmodel.VoiceEnrollmentViewModelFactory(
            application,
            com.app.assistant.repository.SettingsRepository.getInstance(application),
            com.app.assistant.viewmodel.MainViewModelFactory.okHttpClient
        )
    }

    private val memoryViewModel: com.app.assistant.viewmodel.MemoryViewModel by viewModels {
        com.app.assistant.viewmodel.MemoryViewModelFactory(application)
    }

    private lateinit var textToSpeechManager: com.app.assistant.tts.TtsManager
    private lateinit var speechRecognizerManager: com.app.assistant.speech.SpeechRecognizerManager

    private var isScreenServiceRunning = false
    private var isActivityStarted = false
    private var activeCollectionJob: kotlinx.coroutines.Job? = null
    private var lastWakeWordTriggerMs: Long = 0L

    private val screenCaptureLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, com.app.assistant.camera.ScreenCaptureService::class.java).apply {
                action = com.app.assistant.camera.ScreenCaptureService.ACTION_START
                putExtra(com.app.assistant.camera.ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(com.app.assistant.camera.ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            com.app.assistant.camera.ScreenCaptureServiceHelper.isMicMuted = viewModel.isMicMuted.value
            com.app.assistant.camera.ScreenCaptureServiceHelper.isHandsFreeActive = viewModel.isHandsFreeModeActive.value
            ContextCompat.startForegroundService(this, serviceIntent)
            isScreenServiceRunning = true
            viewModel.setScreenModeActive(true)
        } else {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
            isScreenServiceRunning = false
            viewModel.setScreenModeActive(false)
        }
    }

    private fun startScreenCaptureFlow() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val config = android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()
                mediaProjectionManager.createScreenCaptureIntent(config)
            } else {
                mediaProjectionManager.createScreenCaptureIntent()
            }
            screenCaptureLauncher.launch(intent)
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("MainActivity", "Failed to launch screen capture intent", e)
            Toast.makeText(this, "Screen capture not supported or failed to launch", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopScreenCaptureService() {
        val serviceIntent = Intent(this, com.app.assistant.camera.ScreenCaptureService::class.java).apply {
            action = com.app.assistant.camera.ScreenCaptureService.ACTION_STOP
        }
        startService(serviceIntent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.app.assistant.common.BubblyCrashHandler.install()
        super.onCreate(savedInstanceState)
        allowOnLockScreen()
        enableEdgeToEdge()
        
        textToSpeechManager = com.app.assistant.tts.TtsEngineSelector(
            context = this,
            settingsRepository = com.app.assistant.repository.SettingsRepository.getInstance(application)
        ) { isSpeaking ->
            viewModel.setSpeaking(isSpeaking)
            if (::speechRecognizerManager.isInitialized) {
                speechRecognizerManager.isTtsSpeaking = isSpeaking
            }
        }
        speechRecognizerManager = com.app.assistant.speech.SpeechRecognizerManager(this, lifecycleScope)
        speechRecognizerManager.preLoadModelAsync()
        speechRecognizerManager.shouldIgnoreUiHidden = {
            viewModel.isScreenModeActive.value
        }
        speechRecognizerManager.onBargeInRequested = {
            runOnUiThread {
                textToSpeechManager.stop()
                viewModel.setSpeaking(false)
            }
        }
        speechRecognizerManager.onAudioFocusLost = {
            runOnUiThread {
                pendingMicRestartJob?.cancel()
                pendingMicRestartJob = null
                viewModel.isWakePhraseRestartPending = false
                viewModel.setListening(false)
                viewModel.setVoiceProcessing(false)
                viewModel.setMicReady(false)
                viewModel.conversationStateMachine.onAudioFocusLost()
            }
        }
        speechRecognizerManager.onErrorWithMessage = { errorCode, message ->
            runOnUiThread {
                val suppressInHandsFree = viewModel.isHandsFreeModeActive.value &&
                    (errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
                        errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                viewModel.onVoiceError(if (suppressInHandsFree) "" else message)
            }
        }

        WakeWordServiceState.onStopRequestedFromNotification = {
            runOnUiThread {
                settingsViewModel.updateWakeWordEnabled(false)
            }
        }
        WakeWordServiceState.onMuteToggleRequestedFromNotification = {
            runOnUiThread {
                viewModel.setMicMuted(WakeWordServiceState.isMuted.value)
            }
        }

        com.app.assistant.camera.ScreenCaptureServiceHelper.onServiceStopped = {
            runOnUiThread {
                isScreenServiceRunning = false
                viewModel.setScreenModeActive(false)
            }
        }
        com.app.assistant.camera.ScreenCaptureServiceHelper.onToggleMuteRequested = {
            runOnUiThread {
                viewModel.toggleMicMute()
            }
        }


        lifecycleScope.launch {
            viewModel.isScreenModeActive.collect { active ->
                if (active) {
                    if (!isScreenServiceRunning) {
                        startScreenCaptureFlow()
                    }
                } else {
                    if (isScreenServiceRunning) {
                        isScreenServiceRunning = false
                        stopScreenCaptureService()
                    }
                }
                updateCollectionState()
            }
        }

        setContent {
            BubblyAppRoot(
                mainViewModel = viewModel,
                settingsViewModel = settingsViewModel,
                voiceEnrollmentViewModel = voiceEnrollmentViewModel,
                memoryViewModel = memoryViewModel,
                onToggleVisionMode = {
                    toggleVisionModeWithPermissionCheck()
                },
                onToggleScreenMode = {
                    toggleScreenModeWithPermissionCheck()
                }
            )
        }

        handleWakeWordIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeWordIntent(intent)
    }

    private fun handleWakeWordIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(WakeWordForegroundService.EXTRA_WAKE_WORD_TRIGGERED, false) == true) {
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_WORD_TRIGGERED)
            handleWakeWordTrigger()
        }
    }

    private fun handleWakeWordTrigger() {
        val now = System.currentTimeMillis()
        if (now - lastWakeWordTriggerMs < WAKE_WORD_TRIGGER_DEBOUNCE_MS) return
        lastWakeWordTriggerMs = now

        if (viewModel.isMicMuted.value) return
        WakeWordForegroundService.cancelWakeAlertNotification(this)
        triggerVibration()
        if (textToSpeechManager.isSpeaking()) {
            textToSpeechManager.stop()
            viewModel.setSpeaking(false)
        }
        if (::speechRecognizerManager.isInitialized && !speechRecognizerManager.isListeningActive()) {
            val wakeState = WakeWordServiceState.state.value
            val needsMicReleaseDelay = wakeState == WakeWordState.LISTENING ||
                wakeState == WakeWordState.STARTING ||
                wakeState == WakeWordState.TRIGGERED
            if (needsMicReleaseDelay) {
                pendingMicRestartJob?.cancel()
                viewModel.isWakePhraseRestartPending = true
                pauseWakeWordForActiveCapture()
                pendingMicRestartJob = lifecycleScope.launch {
                    delay(180)
                    viewModel.isWakePhraseRestartPending = false
                    if (!viewModel.isMicMuted.value && !speechRecognizerManager.isListeningActive()) {
                        startSpeechRecognition(
                            isHandsFree = viewModel.isHandsFreeModeActive.value,
                            fromWakePhrase = true
                        )
                    }
                }
            } else {
                startSpeechRecognition(
                    isHandsFree = viewModel.isHandsFreeModeActive.value,
                    fromWakePhrase = true
                )
            }
        }
    }

    private fun shouldRunWakeWordService(): Boolean {
        return com.app.assistant.voice.WakePhraseActivationPolicy.canRunLocalWakeWord(
            isWakeWordEnabled = settingsViewModel.isWakeWordEnabled.value,
            isModelInstalled = settingsViewModel.isWakeWordModelInstalled.value,
            hasMicPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    private fun pauseWakeWordForActiveCapture() {
        val state = WakeWordServiceState.state.value
        if (state == WakeWordState.LISTENING ||
            state == WakeWordState.STARTING ||
            state == WakeWordState.TRIGGERED
        ) {
            WakeWordForegroundService.sendAction(this, WakeWordForegroundService.ACTION_PAUSE)
        }
    }

    private fun resumeWakeWordIfAppropriate() {
        val shouldResume = com.app.assistant.voice.WakePhraseActivationPolicy.shouldResumeWakeWordAfterCommand(
            canRunWakeWord = shouldRunWakeWordService(),
            isHandsFreeActive = viewModel.isHandsFreeModeActive.value,
            isListening = viewModel.isListening.value,
            isVoiceProcessing = viewModel.isVoiceProcessing.value,
            isSpeaking = viewModel.isSpeaking.value,
            isSecurityVoiceCapturing = viewModel.activeAuthChallenge.value?.isCapturingVoice == true,
            isWakePhraseRestartPending = viewModel.isWakePhraseRestartPending,
            isRecognizerActive = ::speechRecognizerManager.isInitialized && speechRecognizerManager.isListeningActive(),
            currentWakeWordState = WakeWordServiceState.state.value
        )
        if (shouldResume) {
            WakeWordForegroundService.sendAction(this, WakeWordForegroundService.ACTION_RESUME)
        }
    }

    private var pendingMicRestartJob: kotlinx.coroutines.Job? = null

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        WakeWordServiceState.isAppInForeground = true
        WakeWordForegroundService.cancelWakeAlertNotification(this)
        updateCollectionState()
    }

    override fun onStop() {
        super.onStop()
        pendingMicRestartJob?.cancel()
        pendingMicRestartJob = null
        viewModel.isWakePhraseRestartPending = false
        viewModel.conversationStateMachine.onAppBackgrounded(
            keepListeningForScreenMode = viewModel.isScreenModeActive.value
        )
        isActivityStarted = false
        WakeWordServiceState.isAppInForeground = false
        updateCollectionState()
    }

    private fun updateCollectionState() {
        val shouldCollect = isActivityStarted || viewModel.isScreenModeActive.value
        if (shouldCollect) {
            startActiveCollection()
        } else {
            stopActiveCollection()
        }
    }

    private fun startActiveCollection() {
        if (activeCollectionJob != null) return
        
        com.app.assistant.common.RedactingLogger.d("MainActivity", "Starting active flow collection (Activity started: $isActivityStarted, Screen mode active: ${viewModel.isScreenModeActive.value})")
        activeCollectionJob = lifecycleScope.launch {
            // uiEvent collection
            launch {
                viewModel.uiEvent.collect { event ->
                    handleUiEvent(event)
                }
            }
            
            // isMicMuted collection
            launch {
                viewModel.isMicMuted.collect { muted ->
                    if (::speechRecognizerManager.isInitialized) {
                        speechRecognizerManager.setMicMuted(muted)
                    }
                    com.app.assistant.camera.ScreenCaptureServiceHelper.isMicMuted = muted
                    com.app.assistant.camera.ScreenCaptureServiceHelper.onStateChanged?.invoke()
                    val wwState = WakeWordServiceState.state.value
                    val wwRunning = wwState == WakeWordState.LISTENING ||
                        wwState == WakeWordState.MUTED ||
                        wwState == WakeWordState.PAUSED_FOR_COMMAND ||
                        wwState == WakeWordState.STARTING
                    if (wwRunning && WakeWordServiceState.isMuted.value != muted) {
                        WakeWordForegroundService.sendMuteSync(this@MainActivity, muted)
                    }
                }
            }
            
            // isHandsFreeModeActive collection
            launch {
                var wasHandsFreeActive = false
                viewModel.isHandsFreeModeActive.collect { active ->
                    com.app.assistant.camera.ScreenCaptureServiceHelper.isHandsFreeActive = active
                    com.app.assistant.camera.ScreenCaptureServiceHelper.onStateChanged?.invoke()
                    
                    if (active) {
                        wasHandsFreeActive = true
                        pauseWakeWordForActiveCapture()
                        if (::speechRecognizerManager.isInitialized && !speechRecognizerManager.isListeningActive()) {
                            startSpeechRecognition(isHandsFree = true)
                        }
                    } else {
                        if (wasHandsFreeActive) {
                            wasHandsFreeActive = false
                            speechRecognizerManager.stop()
                            resumeWakeWordIfAppropriate()
                        }
                    }
                }
            }

            // Wake-word foreground service lifecycle sync
            launch {
                combine(
                    settingsViewModel.isWakeWordEnabled,
                    settingsViewModel.isWakeWordModelInstalled
                ) { enabled, installed -> enabled to installed }.collect { (enabled, installed) ->
                    if (enabled && installed) {
                        val hasMic = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!hasMic) {
                            settingsViewModel.updateWakeWordEnabled(false)
                            Toast.makeText(
                                this@MainActivity,
                                "Microphone permission is required for \"Hey Bubbly\" wake word.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            val wwState = WakeWordServiceState.state.value
                            val shouldStart = wwState == WakeWordState.STOPPED ||
                                wwState == WakeWordState.MODEL_MISSING ||
                                wwState == WakeWordState.PERMISSION_DENIED ||
                                wwState == WakeWordState.ERROR
                            if (shouldStart && !viewModel.isHandsFreeModeActive.value) {
                                WakeWordServiceState.setMuted(viewModel.isMicMuted.value)
                                WakeWordForegroundService.sendAction(
                                    this@MainActivity,
                                    WakeWordForegroundService.ACTION_START
                                )
                            }
                        }
                    } else if (WakeWordServiceState.state.value != WakeWordState.STOPPED) {
                        WakeWordForegroundService.sendAction(
                            this@MainActivity,
                            WakeWordForegroundService.ACTION_STOP
                        )
                    }
                }
            }

            // Wake-word detection events -> hand off to command recognition
            launch {
                WakeWordServiceState.detectionEvents.collect {
                    handleWakeWordTrigger()
                }
            }

            // Auto-resume wake-word service once command capture & TTS finish
            launch {
                combine(
                    viewModel.isListening,
                    viewModel.isVoiceProcessing,
                    viewModel.isSpeaking,
                    viewModel.isHandsFreeModeActive
                ) { listening, processing, speaking, handsFree ->
                    !listening && !processing && !speaking && !handsFree
                }.collect { isIdle ->
                    if (isIdle) {
                        delay(600)
                        resumeWakeWordIfAppropriate()
                    }
                }
            }
        }
    }

    private fun stopActiveCollection() {
        if (activeCollectionJob == null) return
        com.app.assistant.common.RedactingLogger.d("MainActivity", "Stopping active flow collection")
        activeCollectionJob?.cancel()
        activeCollectionJob = null
    }

    private fun handleUiEvent(event: UIEvent) {
        when (event) {
            is UIEvent.RequestPermissions -> {
                ActivityCompat.requestPermissions(this@MainActivity, event.permissions, event.requestCode)
            }

            is UIEvent.StartIntent -> {
                try {
                    val intent = event.intent
                    if (intent.action == Intent.ACTION_CALL) {
                        if (!isExternalAudioDeviceConnected()) {
                            intent.putExtra("android.telecom.extra.START_CALL_WITH_SPEAKERPHONE", true)
                        }
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    com.app.assistant.common.RedactingLogger.e("MainActivity", "Error starting intent", e)
                }
            }

            is UIEvent.ShowToast -> {
                Toast.makeText(this@MainActivity, event.message, Toast.LENGTH_SHORT).show()
            }

            is UIEvent.SpeakText -> {
                if (!viewModel.isListening.value && !viewModel.isVoiceProcessing.value) {
                    textToSpeechManager.speak(event.text, event.queueMode)
                }
            }

            is UIEvent.StopSpeaking -> {
                textToSpeechManager.stop()
            }

            is UIEvent.StartSpeechRecognition -> {
                startSpeechRecognition(isHandsFree = viewModel.isHandsFreeModeActive.value)
            }

            is UIEvent.RestartCommandListening -> {
                com.app.assistant.common.RedactingLogger.i(
                    "MainActivity",
                    "Handling UIEvent.RestartCommandListening fromWake=${event.fromWakePhrase} delayMs=${event.delayMs}."
                )
                pendingMicRestartJob?.cancel()
                viewModel.isWakePhraseRestartPending = true
                pauseWakeWordForActiveCapture()
                pendingMicRestartJob = lifecycleScope.launch {
                    // Let prior one-shot SpeechRecognizer or KWS AudioRecord finish releasing cleanly.
                    delay(event.delayMs)
                    viewModel.isWakePhraseRestartPending = false
                    if (!viewModel.isMicMuted.value && !viewModel.isSpeaking.value) {
                        com.app.assistant.common.RedactingLogger.i("MainActivity", "Restarting command listening after wake phrase.")
                        startSpeechRecognition(
                            isHandsFree = viewModel.isHandsFreeModeActive.value,
                            fromWakePhrase = event.fromWakePhrase
                        )
                    } else {
                        viewModel.conversationStateMachine.onInterruptedOrCancelled()
                        com.app.assistant.common.RedactingLogger.i("MainActivity", "Skipped command restart (muted=${viewModel.isMicMuted.value}, speaking=${viewModel.isSpeaking.value}).")
                    }
                }
            }

            is UIEvent.StopSpeechRecognition -> {
                pendingMicRestartJob?.cancel()
                pendingMicRestartJob = null
                viewModel.isWakePhraseRestartPending = false
                viewModel.conversationStateMachine.onInterruptedOrCancelled()
                speechRecognizerManager.stop()
            }

            is UIEvent.GetLocationForWeather -> {
                getCurrentLocationForWeather(event)
            }

            is UIEvent.ResolveLocationSettings -> {
                try {
                    event.exception.startResolutionForResult(this@MainActivity, 104)
                } catch (sendEx: IntentSender.SendIntentException) {
                    com.app.assistant.common.RedactingLogger.e("MainActivity", "Error showing location settings dialog: ${sendEx.message}")
                }
            }

            is UIEvent.RequestBiometricAuth -> {
                com.app.assistant.security.SecurityRuntime.getInstance(this@MainActivity)
                    .biometricAuthManager
                    .authenticate(
                        activity = this@MainActivity,
                        title = event.title,
                        subtitle = event.subtitle,
                        description = event.description,
                        requireStrongOnly = event.requireStrongOnly,
                        allowDeviceCredential = event.allowDeviceCredential,
                        onOutcome = { outcome ->
                            runOnUiThread {
                                viewModel.onBiometricOutcome(outcome)
                            }
                        }
                    )
            }
        }
    }

    private fun toggleScreenModeWithPermissionCheck() {
        if (viewModel.isScreenModeActive.value) {
            viewModel.setScreenModeActive(false)
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 103)
                    return
                }
            }
            startScreenCaptureFlow()
        }
    }

    private fun startSpeechRecognition(
        isHandsFree: Boolean = false,
        fromWakePhrase: Boolean = false
    ) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            viewModel.conversationStateMachine.onPermissionDenied()
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return
        }

        // Prevent microphone contention with the foreground wake-word spotter
        pauseWakeWordForActiveCapture()

        if (textToSpeechManager.isSpeaking()) {
            textToSpeechManager.stop()
        }

        val sessionId = viewModel.conversationStateMachine.beginListeningSession(fromWakePhrase = fromWakePhrase)

        speechRecognizerManager.startListening(
            isHandsFree = isHandsFree,
            listener = object : com.app.assistant.speech.SpeechRecognizerManager.SpeechListener {
                override fun onReadyForSpeech() {
                    if (sessionId != viewModel.conversationStateMachine.currentSessionId()) return
                    viewModel.setMicReady(true)
                }

                override fun onAudioLevelChanged(level: Float) {
                    if (sessionId != viewModel.conversationStateMachine.currentSessionId()) return
                    viewModel.setAudioAmplitude(level)
                }

                override fun onBeginningOfSpeech() {
                    if (sessionId != viewModel.conversationStateMachine.currentSessionId()) return
                    viewModel.setListening(true)
                    viewModel.setVoiceProcessing(false)
                    if (textToSpeechManager.isSpeaking()) {
                        textToSpeechManager.stop()
                    }
                }

                override fun onEndOfSpeech() {
                    if (sessionId != viewModel.conversationStateMachine.currentSessionId()) return
                    viewModel.setListening(false)
                    viewModel.setVoiceProcessing(true)
                    viewModel.setAudioAmplitude(0f)
                    triggerVibration()
                }

                override fun onError(errorCode: Int) {
                    val recovery = viewModel.handleSpeechError(sessionId, errorCode, isHandsFree)
                    when {
                        recovery is com.app.assistant.voice.RecoveryAction.RetryCommandListening &&
                            !viewModel.isMicMuted.value && !viewModel.isSpeaking.value -> {
                            pendingMicRestartJob?.cancel()
                            pendingMicRestartJob = lifecycleScope.launch {
                                delay(recovery.delayMs)
                                viewModel.isWakePhraseRestartPending = false
                                if (!viewModel.isMicMuted.value && !viewModel.isSpeaking.value) {
                                    startSpeechRecognition(isHandsFree = isHandsFree, fromWakePhrase = true)
                                }
                            }
                        }
                        viewModel.isHandsFreeModeActive.value &&
                            VoiceErrorMapper.isRetriableInHandsFree(errorCode) &&
                            !viewModel.isMicMuted.value -> {
                            pendingMicRestartJob?.cancel()
                            pendingMicRestartJob = lifecycleScope.launch {
                                delay(500)
                                if (viewModel.isHandsFreeModeActive.value && !viewModel.isMicMuted.value) {
                                    startSpeechRecognition(isHandsFree = true, fromWakePhrase = false)
                                }
                            }
                        }
                        !viewModel.isHandsFreeModeActive.value && !viewModel.isWakePhraseRestartPending -> {
                            lifecycleScope.launch {
                                delay(400)
                                resumeWakeWordIfAppropriate()
                            }
                        }
                    }
                }

                override fun onResults(recognizedText: String) {
                    viewModel.setListening(false)
                    viewModel.setVoiceProcessing(false)
                    viewModel.setAudioAmplitude(0f)
                    if (!viewModel.isHandsFreeModeActive.value) {
                        viewModel.setMicReady(false)
                    }
                    if (recognizedText.isNotBlank()) {
                        if (viewModel.isVisionModeActive.value || viewModel.isScreenModeActive.value) {
                            val startTimestamp = speechRecognizerManager.speechStartTimestamp
                            viewModel.onSpeechRecognizedWithVision(recognizedText, startTimestamp, sessionId)
                        } else {
                            viewModel.onSpeechRecognized(recognizedText, sessionId)
                        }
                    } else {
                        val recovery = viewModel.handleEmptySpeechResult(sessionId)
                        if (recovery is com.app.assistant.voice.RecoveryAction.RetryCommandListening &&
                            !viewModel.isMicMuted.value && !viewModel.isSpeaking.value
                        ) {
                            pendingMicRestartJob?.cancel()
                            pendingMicRestartJob = lifecycleScope.launch {
                                delay(recovery.delayMs)
                                viewModel.isWakePhraseRestartPending = false
                                if (!viewModel.isMicMuted.value && !viewModel.isSpeaking.value) {
                                    startSpeechRecognition(isHandsFree = isHandsFree, fromWakePhrase = true)
                                }
                            }
                        } else if (!viewModel.isHandsFreeModeActive.value) {
                            lifecycleScope.launch {
                                delay(400)
                                resumeWakeWordIfAppropriate()
                            }
                        }
                    }
                }

                override fun onPartialResults(recognizedText: String) {
                    viewModel.onSpeechPartialResult(recognizedText)
                }
            }
        )
    }

    private fun getCurrentLocationForWeather(event: UIEvent.GetLocationForWeather) {
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)

        if (!gpsEnabled) {
            promptEnableLocation()
            viewModel.onLocationFailed(event.loadingItemId, event.speak, "GPS_OFF")
        } else {
            val fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
            val locationRequest =
                LocationRequest
                    .Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
                    .setWaitForAccurateLocation(true)
                    .setMaxUpdates(1)
                    .build()

            val locationCallback =
                object : LocationCallback() {
                    override fun onLocationResult(locationResult: LocationResult) {
                        val location = locationResult.lastLocation
                        if (location != null) {
                            viewModel.onLocationReceived(
                                location.latitude,
                                location.longitude,
                                event.itemId,
                                event.loadingItemId,
                                event.speak,
                                event.categoryName,
                                event.prompt,
                            )
                        } else {
                            viewModel.onLocationFailed(event.loadingItemId, event.speak, "UNAVAILABLE")
                        }
                        fusedLocationClient.removeLocationUpdates(this)
                    }

                    override fun onLocationAvailability(locationAvailability: LocationAvailability) {
                        if (!locationAvailability.isLocationAvailable) {
                            viewModel.onLocationFailed(event.loadingItemId, event.speak, "SUGGEST_CITY")
                        }
                    }
                }

            val permissionGranted =
                ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            if (permissionGranted) {
                fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
            } else {
                viewModel.onLocationFailed(event.loadingItemId, event.speak, "PERMISSION")
            }
        }
    }

    private fun promptEnableLocation() {
        val locationRequest =
            LocationRequest
                .Builder(100, 10000)
                .setMinUpdateIntervalMillis(5000)
                .build()

        val builder = LocationSettingsRequest.Builder().addLocationRequest(locationRequest)
        val settingsClient: SettingsClient = LocationServices.getSettingsClient(this)
        val task: Task<LocationSettingsResponse> = settingsClient.checkLocationSettings(builder.build())

        task.addOnFailureListener { exception ->
            if (exception is ResolvableApiException) {
                try {
                    exception.startResolutionForResult(this@MainActivity, 104)
                } catch (sendEx: IntentSender.SendIntentException) {
                    com.app.assistant.common.RedactingLogger.d("Location", "Error showing location settings dialog: ${sendEx.message}")
                }
            }
        }
    }



    private fun triggerVibration() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager
                @Suppress("DEPRECATION")
                manager?.defaultVibrator ?: (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(100)
                }
            }
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("MainActivity", "Vibration failed", e)
        }
    }

    private fun allowOnLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) { // Android 8.1+
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }

        try {
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                if (keyguardManager.isKeyguardLocked) {
                    keyguardManager.requestDismissKeyguard(this, null)
                }
            }
        } catch (ex: Exception) {
            ex.message?.let { com.app.assistant.common.RedactingLogger.d("Exception Occurred", it) }
        }
    }

    private fun toggleVisionModeWithPermissionCheck() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 102)
        } else {
            viewModel.toggleVisionMode()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            101 -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    startSpeechRecognition()
                } else {
                    Toast.makeText(this, "Audio permission is required for speech recognition", Toast.LENGTH_SHORT).show()
                }
            }
            102 -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    viewModel.toggleVisionMode()
                } else {
                    Toast.makeText(this, "Camera permission is required for Vision Mode", Toast.LENGTH_SHORT).show()
                }
            }
            103 -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    startScreenCaptureFlow()
                } else {
                    Toast.makeText(this, "Notification permission is required to show controls in the status bar", Toast.LENGTH_LONG).show()
                    startScreenCaptureFlow()
                }
            }
        }
    }

    private fun isExternalAudioDeviceConnected(): Boolean {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        for (device in devices) {
            val type = device.type
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                type == AudioDeviceInfo.TYPE_USB_HEADSET
            ) {
                return true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    return true
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    type == AudioDeviceInfo.TYPE_BLE_BROADCAST
                ) {
                    return true
                }
            }
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        com.app.assistant.camera.ScreenCaptureServiceHelper.onServiceStopped = null
        com.app.assistant.camera.ScreenCaptureServiceHelper.onToggleMuteRequested = null
        WakeWordServiceState.onStopRequestedFromNotification = null
        WakeWordServiceState.onMuteToggleRequestedFromNotification = null

        if (isFinishing) {
            if (isScreenServiceRunning) {
                stopScreenCaptureService()
            }
        }
        textToSpeechManager.shutdown()
        speechRecognizerManager.destroy()
    }

    companion object {
        private const val WAKE_WORD_TRIGGER_DEBOUNCE_MS = 1500L
    }
}
