package com.app.assistant.viewmodel

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.assistant.db.DynamicConversationRepository
import com.app.assistant.db.SyncStateList
import com.app.assistant.model.Conversation
import com.app.assistant.model.Group
import com.app.assistant.model.Attachment
import com.app.assistant.repository.SettingsRepository
import com.app.assistant.usecase.CallContactUseCase
import com.app.assistant.usecase.GetWeatherUseCase
import com.app.assistant.usecase.NavigateUseCase
import com.app.assistant.usecase.PlaySongUseCase
import com.app.assistant.usecase.ProcessChatCommandUseCase
import com.app.assistant.usecase.SetAlarmUseCase
import com.app.assistant.usecase.SetReminderUseCase
import com.app.assistant.util.Category
import com.app.assistant.util.Constants.MAIN_CONTEXT
import com.app.assistant.util.Constants.HANDS_FREE_MODE_IMAGE_CONTEXT
import com.app.assistant.util.LockState
import com.app.assistant.classifier.TextClassifierHelper
import com.google.mediapipe.tasks.text.textclassifier.TextClassifierResult
import com.app.assistant.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.domain.MicPrivacyState
import com.app.assistant.domain.QuickActionShortcut
import com.app.assistant.domain.VoiceAuthBadgeState
import com.app.assistant.voice.WakeWordServiceState
import com.app.assistant.voice.WakeWordState
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.reflect.Modifier
import java.net.URI
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class MainViewModel(
    application: Application,
    private val speak: Boolean,
    internal val settingsRepository: SettingsRepository,
    private val repository: DynamicConversationRepository,
    internal val callContactUseCase: CallContactUseCase,
    internal val playSongUseCase: PlaySongUseCase,
    internal val navigateUseCase: NavigateUseCase,
    internal val getWeatherUseCase: GetWeatherUseCase,
    internal val setAlarmUseCase: SetAlarmUseCase,
    internal val setReminderUseCase: SetReminderUseCase,
    internal val processChatCommandUseCase: ProcessChatCommandUseCase,
    internal val contactsRepository: com.app.assistant.repository.ContactsRepository =
        com.app.assistant.repository.ContactsRepository(application),
    internal val localMemoryRepository: com.app.assistant.repository.LocalMemoryRepository =
        com.app.assistant.repository.LocalMemoryRepository(
            com.app.assistant.db.AppDatabase.getDatabase(application).memoryDao()
        ),
    internal val aiOrchestrator: com.app.assistant.ai.AiOrchestrator? = null,
) : AndroidViewModel(application) {
    private val _question = MutableStateFlow("")
    val question: StateFlow<String> = _question.asStateFlow()

    private val _selectedAttachments = MutableStateFlow<List<Attachment>>(emptyList())
    val selectedAttachments: StateFlow<List<Attachment>> = _selectedAttachments.asStateFlow()

    private val _pendingAttachmentConsent = MutableStateFlow<com.app.assistant.ai.PendingAttachmentConsent?>(null)
    val pendingAttachmentConsent: StateFlow<com.app.assistant.ai.PendingAttachmentConsent?> =
        _pendingAttachmentConsent.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private var activeStreamJob: kotlinx.coroutines.Job? = null
    private val lastApprovedAttachmentIds = mutableSetOf<Long>()

    fun cancelActiveGeneration() {
        activeStreamJob?.cancel()
        activeStreamJob = null
        _isGenerating.value = false
    }

    fun resolvePendingAttachmentConsent(approvedIds: Set<Long>) {
        val pending = _pendingAttachmentConsent.value ?: return
        _pendingAttachmentConsent.value = null
        val approved = pending.attachments
            .filter { it.id in approvedIds }
            .map { it.copy(approvedForExternalUpload = true) }
        val denied = pending.attachments.filterNot { it.id in approvedIds }
        com.app.assistant.common.RedactingLogger.i(
            "MainViewModel",
            "Attachment consent resolved: approved=${approved.size} denied=${denied.size}"
        )
        if (denied.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                denied.forEach { att ->
                    try {
                        val f = java.io.File(att.filePath)
                        if (f.exists()) f.delete()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        lastApprovedAttachmentIds.clear()
        lastApprovedAttachmentIds.addAll(approved.map { it.id })
        _question.value = pending.questionText
        _selectedAttachments.value = approved
        processQuestion(
            speak = pending.isVoiceSpeak,
            bypassAttachmentConsent = true
        )
    }

    fun cancelPendingAttachmentConsent() {
        val pending = _pendingAttachmentConsent.value ?: return
        _pendingAttachmentConsent.value = null
        _question.value = pending.questionText
        _selectedAttachments.value = pending.attachments
    }

    private fun compressImageIfNeeded(context: android.content.Context, uri: android.net.Uri): ByteArray? {
        val mimeType = context.contentResolver.getType(uri) ?: return null
        if (!mimeType.startsWith("image/")) {
            return null
        }
        try {
            // First read EXIF rotation
            var rotation = 0
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val exif = android.media.ExifInterface(stream)
                    val orientation = exif.getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                    rotation = when (orientation) {
                        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("MainViewModel", "Failed to parse EXIF orientation", e)
            }

            // Decode dimensions only
            val options = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, options)
            }

            val width = options.outWidth
            val height = options.outHeight
            if (width <= 0 || height <= 0) return null

            // Calculate sample size (approximate scaling down during decode)
            val maxDim = 1200
            var inSampleSize = 1
            if (width > maxDim || height > maxDim) {
                val halfWidth = width / 2
                val halfHeight = height / 2
                while ((halfWidth / inSampleSize) >= maxDim || (halfHeight / inSampleSize) >= maxDim) {
                    inSampleSize *= 2
                }
            }

            // Decode full image with sample size
            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
            }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return null

            // Precise scaling to max 1200px
            val currentWidth = bitmap.width
            val currentHeight = bitmap.height
            val scaledBitmap = if (currentWidth > maxDim || currentHeight > maxDim) {
                val ratio = currentWidth.toFloat() / currentHeight.toFloat()
                val (newWidth, newHeight) = if (currentWidth > currentHeight) {
                    maxDim to (maxDim / ratio).toInt()
                } else {
                    (maxDim * ratio).toInt() to maxDim
                }
                android.graphics.Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true).also {
                    if (it != bitmap) {
                        bitmap.recycle()
                    }
                }
            } else {
                bitmap
            }

            // Correct EXIF rotation
            val rotatedBitmap = if (rotation != 0) {
                val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
                android.graphics.Bitmap.createBitmap(
                    scaledBitmap, 0, 0, scaledBitmap.width, scaledBitmap.height, matrix, true
                ).also {
                    if (it != scaledBitmap) {
                        scaledBitmap.recycle()
                    }
                }
            } else {
                scaledBitmap
            }

            // Compress to JPEG 80%
            val outputStream = java.io.ByteArrayOutputStream()
            rotatedBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, outputStream)
            val compressedBytes = outputStream.toByteArray()
            rotatedBitmap.recycle()
            return compressedBytes
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("MainViewModel", "Error compressing image", e)
            return null
        }
    }

    fun addSelectedAttachment(uri: android.net.Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>().applicationContext
            val contentResolver = context.contentResolver
            var fileName = "file_${System.currentTimeMillis()}"
            var mimeType = contentResolver.getType(uri) ?: "*/*"
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1 && cursor.moveToFirst()) {
                    fileName = cursor.getString(nameIndex)
                }
            }
            try {
                val isImage = mimeType.startsWith("image/") || 
                              fileName.endsWith(".jpg", ignoreCase = true) || 
                              fileName.endsWith(".jpeg", ignoreCase = true) || 
                              fileName.endsWith(".png", ignoreCase = true) || 
                              fileName.endsWith(".webp", ignoreCase = true)

                var fileBytes: ByteArray? = null
                if (isImage) {
                    fileBytes = compressImageIfNeeded(context, uri)
                    if (fileBytes != null) {
                        mimeType = "image/jpeg"
                        if (!fileName.lowercase().endsWith(".jpg") && !fileName.lowercase().endsWith(".jpeg")) {
                            val dotIndex = fileName.lastIndexOf('.')
                            fileName = if (dotIndex != -1) {
                                "${fileName.substring(0, dotIndex)}.jpg"
                            } else {
                                "$fileName.jpg"
                            }
                        }
                    }
                }

                if (fileBytes == null) {
                    val inputStream = contentResolver.openInputStream(uri) ?: return@launch
                    fileBytes = inputStream.readBytes()
                    inputStream.close()
                }

                val (encryptedBytes, iv) = com.app.assistant.db.EncryptionUtil.encryptFile(fileBytes)

                val attachmentsDir = java.io.File(context.filesDir, "attachments")
                if (!attachmentsDir.exists()) {
                    attachmentsDir.mkdirs()
                }

                val targetFile = java.io.File(attachmentsDir, "file_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}.enc")
                targetFile.writeBytes(encryptedBytes)

                val attachment = Attachment(
                    filePath = targetFile.absolutePath,
                    mimeType = mimeType,
                    fileName = fileName,
                    iv = iv
                )
                _selectedAttachments.value = _selectedAttachments.value + attachment
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("MainViewModel", "Failed to add attachment", e)
            }
        }
    }

    fun removeSelectedAttachment(attachment: Attachment) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = java.io.File(attachment.filePath)
                if (file.exists()) {
                    file.delete()
                }
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("MainViewModel", "Unexpected error", e)
            }
            _selectedAttachments.value = _selectedAttachments.value - attachment
        }
    }

    fun setQuestion(text: String) {
        _question.value = text
    }

    val chatList: SyncStateList by lazy {
        SyncStateList(repository, viewModelScope)
    }
    var currentGroupId: Long = -1L
        private set
    private val _showBottomSheet = MutableStateFlow(false)
    val showBottomSheet: StateFlow<Boolean> = _showBottomSheet.asStateFlow()

    fun setShowBottomSheet(show: Boolean) {
        _showBottomSheet.value = show
    }
    private val _isLanguageLoading = MutableStateFlow(false)
    val isLanguageLoading: StateFlow<Boolean> = _isLanguageLoading
    private val _showToastEvent = MutableSharedFlow<String>()
    val showToastEvent = _showToastEvent.asSharedFlow()

    // For custom ui
    private val _isCustomUI = MutableStateFlow(false)
    val isCustomUI: StateFlow<Boolean> = _isCustomUI

    // For custom ui half page
    private val _isCustomUIHalfPage = MutableStateFlow(false)
    val isCustomUIHalfPage: StateFlow<Boolean> = _isCustomUIHalfPage

    private var _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _audioAmplitude = MutableStateFlow(0f)
    val audioAmplitude: StateFlow<Float> = _audioAmplitude.asStateFlow()

    fun setAudioAmplitude(amplitude: Float) {
        _audioAmplitude.value = amplitude
    }

    private val _isVoiceProcessing = MutableStateFlow(false)
    val isVoiceProcessing: StateFlow<Boolean> = _isVoiceProcessing.asStateFlow()

    private val _isHandsFreeModeActive = MutableStateFlow(false)
    val isHandsFreeModeActive: StateFlow<Boolean> = _isHandsFreeModeActive.asStateFlow()

    private val _isVisionModeActive = MutableStateFlow(false)
    val isVisionModeActive: StateFlow<Boolean> = _isVisionModeActive.asStateFlow()

    fun toggleVisionMode() {
        val active = !_isVisionModeActive.value
        _isVisionModeActive.value = active
        if (active) {
            _isScreenModeActive.value = false
        }
        com.app.assistant.camera.VisualBufferManager.clear()
    }

    private val _isScreenModeActive = MutableStateFlow(false)
    val isScreenModeActive: StateFlow<Boolean> = _isScreenModeActive.asStateFlow()

    fun toggleScreenMode() {
        val active = !_isScreenModeActive.value
        _isScreenModeActive.value = active
        if (active) {
            _isVisionModeActive.value = false
        }
        com.app.assistant.camera.VisualBufferManager.clear()
    }

    fun setScreenModeActive(active: Boolean) {
        _isScreenModeActive.value = active
        if (active) {
            _isVisionModeActive.value = false
        }
        com.app.assistant.camera.VisualBufferManager.clear()
    }

    private val _isMicReady = MutableStateFlow(false)
    val isMicReady: StateFlow<Boolean> = _isMicReady.asStateFlow()

    val conversationStateMachine = com.app.assistant.voice.AssistantConversationStateMachine()

    @Volatile
    internal var isWakePhraseRestartPending: Boolean = false

    internal val securityRuntime = com.app.assistant.security.SecurityRuntime.getInstance(application)

    internal val _activeAuthChallenge = MutableStateFlow<com.app.assistant.presentation.components.PendingAuthChallenge?>(null)
    val activeAuthChallenge: StateFlow<com.app.assistant.presentation.components.PendingAuthChallenge?> =
        _activeAuthChallenge.asStateFlow()

    internal val _activeConfirmationRequest = MutableStateFlow<com.app.assistant.domain.PendingActionRequest?>(null)
    val activeConfirmationRequest: StateFlow<com.app.assistant.domain.PendingActionRequest?> =
        _activeConfirmationRequest.asStateFlow()

    internal val _biometricPromptState = MutableStateFlow<com.app.assistant.domain.BiometricPromptState>(
        com.app.assistant.domain.BiometricPromptState.Idle
    )
    val biometricPromptState: StateFlow<com.app.assistant.domain.BiometricPromptState> =
        _biometricPromptState.asStateFlow()

    internal var pendingAfterAuth: (suspend (String) -> Unit)? = null
    internal var pendingAfterConfirm: (suspend () -> Unit)? = null
    internal var pendingActionLoadingId: Long? = null
    internal var pendingActionSpeak: Boolean = false
    internal var pendingActionCategory: Category = Category.OTHER
    internal var securityAudioProcessor: com.app.assistant.speech.AudioHygieneProcessor? = null
    internal var securityAutoStopJob: kotlinx.coroutines.Job? = null
    internal var securityLockoutTickerJob: kotlinx.coroutines.Job? = null
    internal val securityCaptureChunks: MutableList<FloatArray> = java.util.Collections.synchronizedList(mutableListOf())
    internal var pausedWakeWordForSecurityCapture = false
    internal var lastSecurityAmpDispatchMs = 0L

    private val _isMicMuted = MutableStateFlow(false)
    val isMicMuted: StateFlow<Boolean> = _isMicMuted.asStateFlow()

    val isAssistQuickLaunch: Boolean get() = speak

    private val baseAssistantStatus: StateFlow<AssistantStatus> = combine(
        conversationStateMachine.state,
        _isHandsFreeModeActive,
        WakeWordServiceState.state
    ) { convState, handsFree, wakeWordState ->
        when (convState) {
            com.app.assistant.voice.AssistantConversationState.PROCESSING_COMMAND -> AssistantStatus.THINKING
            com.app.assistant.voice.AssistantConversationState.SPEAKING_RESPONSE -> AssistantStatus.SPEAKING
            com.app.assistant.voice.AssistantConversationState.WAKE_PHRASE_DETECTED,
            com.app.assistant.voice.AssistantConversationState.LISTENING_FOR_COMMAND,
            com.app.assistant.voice.AssistantConversationState.ERROR_RECOVERY -> AssistantStatus.LISTENING
            com.app.assistant.voice.AssistantConversationState.IDLE -> {
                if (handsFree || wakeWordState == WakeWordState.LISTENING) {
                    AssistantStatus.WAKE_WORD_ARMED
                } else {
                    AssistantStatus.IDLE
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AssistantStatus.IDLE)

    val assistantStatus: StateFlow<AssistantStatus> = combine(
        baseAssistantStatus,
        _activeAuthChallenge,
        _biometricPromptState
    ) { base, challenge, bioState ->
        when {
            challenge?.isLockedOut == true -> AssistantStatus.LOCKED_OUT
            challenge?.isCapturingVoice == true -> AssistantStatus.LISTENING
            bioState is com.app.assistant.domain.BiometricPromptState.Prompting -> AssistantStatus.BIOMETRIC_REQUIRED
            challenge != null -> AssistantStatus.AUTHENTICATING
            else -> base
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AssistantStatus.IDLE)

    val micPrivacyState: StateFlow<MicPrivacyState> = combine(
        _isMicMuted,
        _isHandsFreeModeActive,
        _isListening,
        _isMicReady,
        WakeWordServiceState.state
    ) { muted, handsFree, listening, micReady, wakeWordState ->
        when {
            muted || wakeWordState == WakeWordState.MUTED -> MicPrivacyState.MUTED
            handsFree -> MicPrivacyState.ACTIVE_HANDS_FREE
            listening || micReady -> MicPrivacyState.ACTIVE_MANUAL
            wakeWordState == WakeWordState.LISTENING -> MicPrivacyState.WAKE_WORD_FOREGROUND
            else -> MicPrivacyState.OFF
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MicPrivacyState.OFF)

    fun currentVoiceAuthBadgeState(): VoiceAuthBadgeState {
        val lockoutUntil = settingsRepository.getLockoutUntilTimestamp()
        if (lockoutUntil > System.currentTimeMillis()) {
            return VoiceAuthBadgeState.LOCKED_OUT
        }
        return if (settingsRepository.isVoiceProfileEnrolled()) {
            VoiceAuthBadgeState.ENROLLED_READY
        } else {
            VoiceAuthBadgeState.NOT_ENROLLED
        }
    }

    val quickActionShortcuts: List<QuickActionShortcut> = listOf(
        QuickActionShortcut("call", "Call", "Contact", "Call ", "call"),
        QuickActionShortcut("sms", "Message", "Send SMS", "Send a message to ", "sms"),
        QuickActionShortcut("alarm", "Alarm", "6 AM", "Set an alarm for 6 AM", "alarm"),
        QuickActionShortcut("remind", "Remind", "8 PM", "Remind me to study at 8 PM", "remind"),
        QuickActionShortcut("weather", "Weather", "Forecast", "What's the weather today?", "weather"),
        QuickActionShortcut("navigate", "Navigate", "Maps", "Navigate to ", "navigate"),
        QuickActionShortcut("music", "Music", "Play song", "Play relaxing music", "music"),
        QuickActionShortcut("open_app", "Open App", "Launch", "Open YouTube", "apps")
    )

    fun toggleMicMute() {
        setMicMuted(!_isMicMuted.value)
    }

    fun setMicMuted(muted: Boolean) {
        if (_isMicMuted.value == muted) return
        _isMicMuted.value = muted
        if (muted) {
            _isListening.value = false
            _isMicReady.value = false
        }
    }

    fun onVoiceError(message: String) {
        _isListening.value = false
        _isVoiceProcessing.value = false
        _isMicReady.value = false
        _audioAmplitude.value = 0f
        if (message.isNotBlank()) {
            triggerToast(message)
        }
    }

    fun setMicReady(ready: Boolean) {
        _isMicReady.value = ready
    }

    fun toggleHandsFreeMode() {
        val modelManager = com.app.assistant.speech.SpeechModelManager(getApplication())
        val isDownloaded = modelManager.isModelDownloaded()
        if (!isDownloaded && !_isHandsFreeModeActive.value) {
            triggerToast("Offline speech models are required for Hands-Free mode. Please download them in settings.")
            return
        }
        setHandsFreeModeActive(!_isHandsFreeModeActive.value)
    }

    fun setHandsFreeModeActive(active: Boolean) {
        if (active) {
            val modelManager = com.app.assistant.speech.SpeechModelManager(getApplication())
            if (!modelManager.isModelDownloaded()) {
                triggerToast("Offline speech models are required for Hands-Free mode. Please download them in settings.")
                return
            }
        }
        _isHandsFreeModeActive.value = active
        if (active) {
            _isCustomUI.value = false // Keep standard layout size so our overlay takes full screen
            _isCustomUIHalfPage.value = false // Clear half-page voice panel flags
            _isListening.value = false
            _isVoiceProcessing.value = false
            _isMicReady.value = false
        } else {
            stopTextToSpeech()
            _isListening.value = false
            _isVoiceProcessing.value = false
            _isMicReady.value = false
            _isMicMuted.value = false // Reset mic mute state when exiting Hands-Free mode
            _isVisionModeActive.value = false // Deactivate vision mode when exiting Hands-Free mode
            _isScreenModeActive.value = false // Deactivate screen mode when exiting Hands-Free mode
        }
    }

    private val _groupList = MutableStateFlow<List<Group>>(emptyList())
    val groupList: StateFlow<List<Group>> = _groupList.asStateFlow()

    private val _isDeletingChat = MutableStateFlow(false)
    val isDeletingChat: StateFlow<Boolean> = _isDeletingChat.asStateFlow()

    // UI Event flow
    internal val _uiEvent = Channel<UIEvent>(Channel.BUFFERED)
    val uiEvent: Flow<UIEvent> = _uiEvent.receiveAsFlow()

    // Classifier
    private lateinit var classifierHelper: TextClassifierHelper

    // LockState
    var lockState: LockState = LockState.None
        internal set(value) {
            // Automatically clear any stored data when lockState is set to None
            if (value is LockState.None) {
                clearLockStateData()
            }
            field = value
        }

    // Track last structured intent for local follow-up pronoun context (cleared on new chat)
    internal var lastStructuredIntent: com.app.assistant.domain.StructuredIntent? = null

    // Classifier listener
    private val listener = object : TextClassifierHelper.TextResultsListener {
        override fun onResult(
            results: TextClassifierResult,
            inferenceTime: Long,
            inputText: String,
            itemId: Long,
            loadingItemId: Long,
            speak: Boolean,
        ) {
            processClassifierResponse(inferenceTime, results, inputText, itemId, loadingItemId, speak)
        }

        override fun onError(error: String) {
            com.app.assistant.common.RedactingLogger.e("Classifier error", "Unable to classify: $error")
        }

        override fun onError(
            error: String,
            itemId: Long,
            loadingItemId: Long,
            speak: Boolean
        ) {
            com.app.assistant.common.RedactingLogger.e("Classifier error", "Unable to classify: $error")
            viewModelScope.launch(Dispatchers.Main) {
                val index = chatList.indexOfFirst { it.id == loadingItemId }
                if (index != -1) {
                    val item = chatList[index].copy(
                        text = "Classification failed to load.",
                        isMe = false,
                        isLoading = false,
                        isStreaming = false,
                        category = Category.OTHER.name
                    )
                    chatList.set(index, item)
                }
            }
        }
    }

    init {
        if (speak) {
            _isCustomUI.value = true
            _isCustomUIHalfPage.value = true
            _isListening.value = true
        }
        if (speak) {
            startSpeechRecognition()
        }
        initializeTextClassifier()
        loadGroup()
    }

    fun expandToFullScreen() {
        if (_isCustomUI.value) {
            _isCustomUI.value = false
        }
        if (_isCustomUIHalfPage.value) {
            _isCustomUIHalfPage.value = false
        }
    }

    private fun loadGroup() {
        viewModelScope.launch {
            _groupList.value = repository.loadAllGroups().toList()
        }
    }

    suspend fun searchGroupIdsByQuery(query: String): Set<Long> = repository.searchGroupIdsByQuery(query)

    fun loadMessagesFromGroup(groupId: Long) {
        viewModelScope.launch {
            val newMessages = repository.loadMessagesForGroup(groupId)
            chatList.clear()
            chatList.addAll(newMessages)
            repository.currentGroupId = groupId
        }
    }

    private fun initializeTextClassifier() {
        classifierHelper = TextClassifierHelper(
            context = getApplication<Application>().applicationContext,
            listener = listener,
        )
    }

    fun setSpeaking(speaking: Boolean) {
        _isSpeaking.value = speaking
        if (speaking) {
            conversationStateMachine.onTtsStarted()
        } else {
            conversationStateMachine.onTtsFinished(_isHandsFreeModeActive.value)
        }
    }

    fun setListening(listening: Boolean) {
        _isListening.value = listening
    }

    fun setVoiceProcessing(processing: Boolean) {
        _isVoiceProcessing.value = processing
    }

    fun stopTextToSpeech() {
        viewModelScope.launch {
            _uiEvent.send(UIEvent.StopSpeaking)
        }
        _isSpeaking.value = false
    }

    fun shutdownResources() {
        classifierHelper.shutDown()
    }

    fun processQuestion(
        focusManager: FocusManager? = null,
        keyboardController: SoftwareKeyboardController? = null,
        speak: Boolean = false,
        bypassAttachmentConsent: Boolean = false,
    ) {
        val originalQuestion = question.value
        val currentAttachments = _selectedAttachments.value
        val route = com.app.assistant.voice.AssistantCommandRouter.route(
            rawInput = originalQuestion,
            hasActiveLockState = lockState != LockState.None,
            hasAttachments = currentAttachments.isNotEmpty(),
            previousIntent = lastStructuredIntent
        )
        com.app.assistant.common.RedactingLogger.i(
            "MainViewModel",
            "processQuestion route=${route::class.simpleName} len=${originalQuestion.length} lockActive=${lockState != LockState.None}"
        )

        when (route) {
            is com.app.assistant.voice.CommandRouteDecision.ActivateWakeWord -> {
                focusManager?.clearFocus()
                keyboardController?.hide()
                onWakePhraseDetected(
                    sessionId = conversationStateMachine.currentSessionId(),
                    matchMethod = route.matchMethod
                )
                return
            }
            is com.app.assistant.voice.CommandRouteDecision.IgnoreEmpty -> {
                _question.value = ""
                return
            }
            is com.app.assistant.voice.CommandRouteDecision.RunLocalIntent,
            is com.app.assistant.voice.CommandRouteDecision.NeedsAiOrClassifier -> Unit
        }

        val routedQuestionText = when (route) {
            is com.app.assistant.voice.CommandRouteDecision.RunLocalIntent -> route.cleanText
            is com.app.assistant.voice.CommandRouteDecision.NeedsAiOrClassifier -> route.cleanText
            else -> originalQuestion
        }

        // Default-deny gate: never decrypt text/JSON or upload images/PDFs to an external AI
        // provider until the owner explicitly approves each attachment for this request.
        val (targetName, isLocalTarget) = processChatCommandUseCase.getPrimaryTargetInfo()
        val unapprovedExternal = currentAttachments.filterNot { it.approvedForExternalUpload }
        if (!bypassAttachmentConsent &&
            com.app.assistant.ai.ExternalAttachmentConsentPolicy.requiresConsent(unapprovedExternal, isLocalTarget)
        ) {
            focusManager?.clearFocus()
            keyboardController?.hide()
            _pendingAttachmentConsent.value = com.app.assistant.ai.PendingAttachmentConsent(
                questionText = routedQuestionText,
                attachments = currentAttachments,
                targetProviderName = targetName,
                isVoiceSpeak = speak
            )
            _question.value = ""
            _selectedAttachments.value = emptyList()
            return
        }

        _selectedAttachments.value = emptyList()

        focusManager?.clearFocus()
        keyboardController?.hide()
        setQuestion("")

        viewModelScope.launch {
            val itemId: Long
            val processedQuestion = processChatCommandUseCase.cleanAndPunctuate(routedQuestionText)
            val finalQuestionText = withContext(Dispatchers.IO) {
                val finalQuestionBuilder = java.lang.StringBuilder(processedQuestion)
                currentAttachments.forEach { att ->
                    val allowInline = isLocalTarget || att.approvedForExternalUpload
                    if (allowInline && (att.mimeType.startsWith("text/") || att.mimeType == "application/json")) {
                        try {
                            val file = java.io.File(att.filePath)
                            if (file.exists()) {
                                val encryptedBytes = file.readBytes()
                                val decryptedBytes = com.app.assistant.db.EncryptionUtil.decryptFile(encryptedBytes, att.iv)
                                val textContent = String(decryptedBytes, Charsets.UTF_8)
                                finalQuestionBuilder.append("\n\n[Attached File: ${att.fileName}]\n---\n$textContent\n---\n")
                            }
                        } catch (e: java.lang.Exception) {
                            com.app.assistant.common.RedactingLogger.e("MainViewModel", "Failed to extract text attachment", e)
                        }
                    }
                }
                finalQuestionBuilder.toString()
            }

            // Keep persisted/history attachments defaulted to false so future turns never re-upload without fresh consent.
            val historySafeAttachments = currentAttachments.map { it.copy(approvedForExternalUpload = false) }
            val newItem = Conversation(text = finalQuestionText, isMe = true, attachments = historySafeAttachments)

            chatList.add(newItem)
            if (_isCustomUIHalfPage.value) {
                _isCustomUIHalfPage.value = false
            }

            itemId = newItem.id

            val loadingItem = Conversation(text = "", isMe = false, isLoading = true)
            chatList.add(loadingItem)
            val loadingItemId = loadingItem.id

            if (lockState != LockState.None && processChatCommandUseCase.isNegativeOrNotRequired(processedQuestion)) {
                lockState = LockState.None
                classifierHelper.classify(processedQuestion, itemId, loadingItemId, speak)
            } else {
                when (val state = lockState) {
                    is LockState.LockAlarm -> handleAlarmLockState(itemId, loadingItemId, speak, state)
                    is LockState.LockReminder -> handleReminderLockState(itemId, loadingItemId, speak, state)
                    is LockState.LockNavigation -> {
                        lockState = LockState.None
                        navigate(itemId, loadingItemId, speak, Category.NAVIGATION)
                    }
                    is LockState.None -> {
                        val localIntent = com.app.assistant.ai.LocalIntentRulesEngine.classify(
                            rawInput = processedQuestion,
                            previousIntent = lastStructuredIntent
                        )
                        if (localIntent.actionType != com.app.assistant.domain.SupportedActionType.GENERAL_CHAT &&
                            localIntent.confidence >= 0.85f
                        ) {
                            lastStructuredIntent = localIntent
                            dispatchStructuredIntent(localIntent, itemId, loadingItemId, speak)
                        } else {
                            val orchestrator = aiOrchestrator
                            if (orchestrator != null && orchestrator.isProviderConfigured() && hasActiveNetwork()) {
                                val recentTurns = chatList
                                    .filter { it.id != itemId && it.id != loadingItemId && !it.isLoading && it.text.isNotBlank() }
                                    .takeLast(4)
                                    .map { item ->
                                        val role = if (item.isMe) "user" else "assistant"
                                        val clean = com.app.assistant.ai.PromptInjectionGuard.sanitizeUntrustedText(item.text, maxLen = 220)
                                        role to clean
                                    }
                                val planned = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                                    withContext(Dispatchers.IO) {
                                        orchestrator.planIntent(
                                            userInput = com.app.assistant.ai.PromptInjectionGuard.sanitizeUntrustedText(processedQuestion, maxLen = 500),
                                            recentTurns = recentTurns,
                                            previousIntent = lastStructuredIntent,
                                            isOnline = true
                                        )
                                    }
                                }
                                if (planned is com.app.assistant.common.AppResult.Success &&
                                    planned.data.actionType != com.app.assistant.domain.SupportedActionType.GENERAL_CHAT
                                ) {
                                    lastStructuredIntent = planned.data
                                    // Always flows through allowlist-validated dispatcher + independent Phase 5/9B auth gate.
                                    dispatchStructuredIntent(planned.data, itemId, loadingItemId, speak)
                                } else {
                                    classifierHelper.classify(processedQuestion, itemId, loadingItemId, speak)
                                }
                            } else {
                                classifierHelper.classify(processedQuestion, itemId, loadingItemId, speak)
                            }
                        }
                    }
                }
            }
        }
    }



    private fun processClassifierResponse(
        inferenceTime: Long,
        results: TextClassifierResult,
        inputText: String,
        itemId: Long,
        loadingItemId: Long,
        speak: Boolean,
    ) {
        viewModelScope.launch {
            val finalCategory = processChatCommandUseCase.resolveCategory(results, inputText)
            callCommand(finalCategory.name, itemId, loadingItemId, speak)

            val index = chatList.indexOfFirst { it.id == itemId }
            if (index != -1) {
                val updatedItem = chatList[index].copy(category = finalCategory.name)
                chatList.set(index, updatedItem)
            }
            com.app.assistant.common.RedactingLogger.d("Classifier Inference Result", finalCategory.name)
        }
    }

    private fun callCommand(
        categoryFromString: String,
        itemId: Long,
        loadingItemId: Long,
        speak: Boolean,
    ) {
        when (categoryFromString) {
            Category.CALL.name -> {
                callContact(itemId, loadingItemId, speak, Category.CALL)
            }

            Category.OTHER.name -> {
                callAI(loadingItemId, speak, Category.OTHER)
            }

            Category.SETTINGS.name -> {
                callAI(loadingItemId, speak, Category.OTHER)
            }

            Category.SONGS.name -> {
                playSong(itemId, loadingItemId, speak, Category.SONGS)
            }

            Category.NAVIGATION.name -> {
                navigate(itemId, loadingItemId, speak, Category.NAVIGATION)
            }

            Category.WEATHER.name -> {
                fetchWeather(itemId, loadingItemId, speak, Category.WEATHER)
            }

            Category.REMINDER.name -> {
                setReminder(itemId, loadingItemId, speak, Category.REMINDER)
            }

            Category.ALARM.name -> {
                setAlarm(itemId, loadingItemId, speak, Category.ALARM)
            }
        }
    }

    internal fun callAI(
        loadingItemId: Long,
        speak: Boolean,
        category: Category,
    ) {
        activeStreamJob?.cancel()
        val approvedIdsSnapshot = lastApprovedAttachmentIds.toSet()
        lastApprovedAttachmentIds.clear()
        val isLocalOnly = processChatCommandUseCase.isPrimaryTargetLocalOnly()

        activeStreamJob = viewModelScope.launch {
            _isGenerating.value = true
            var fullResponse = ""
            var hasStarted = false
            
            val speakBuffer = StringBuilder()
            var processedAnswerLength = 0
            var isFirstSentence = true
            
            val systemContext = if (_isHandsFreeModeActive.value && (_isVisionModeActive.value || _isScreenModeActive.value)) {
                HANDS_FREE_MODE_IMAGE_CONTEXT
            } else {
                MAIN_CONTEXT
            }
            try {
                processChatCommandUseCase.getAiChatResponseStream(
                    systemContext = systemContext,
                    chatHistory = chatList.toList(),
                    isHandsFreeActive = _isHandsFreeModeActive.value,
                    isVisionActive = _isVisionModeActive.value,
                    isScreenActive = _isScreenModeActive.value,
                    approvedAttachmentIds = approvedIdsSnapshot,
                    isTargetLocalOnly = isLocalOnly
                )
                    .collect { chunk ->
                        if (!hasStarted) {
                            hasStarted = true
                            val index = chatList.indexOfFirst { it.id == loadingItemId }
                            if (index != -1) {
                                val item = chatList[index].copy(
                                    text = "",
                                    isMe = false,
                                    isLoading = false,
                                    isStreaming = true,
                                    category = category.name
                                )
                                chatList.set(index, item)
                            }
                        }
                        fullResponse += chunk
                        val index = chatList.indexOfFirst { it.id == loadingItemId }
                        if (index != -1) {
                            val item = chatList[index].copy(
                                text = fullResponse,
                                isMe = false,
                                isLoading = false,
                                isStreaming = true,
                                category = category.name
                            )
                            chatList.set(index, item)
                        }
                        
                        if (speak) {
                            val actualAnswerText = Conversation(text = fullResponse, isMe = false).getActualAnswer()
                            if (actualAnswerText.length > processedAnswerLength) {
                                val newTokens = actualAnswerText.substring(processedAnswerLength)
                                processedAnswerLength = actualAnswerText.length
                                speakBuffer.append(newTokens)
                                
                                var searchIndex = 0
                                while (searchIndex < speakBuffer.length) {
                                    val boundaryIndex = findSentenceBoundary(speakBuffer, searchIndex)
                                    if (boundaryIndex != -1) {
                                        val sentence = speakBuffer.substring(0, boundaryIndex + 1)
                                        speakBuffer.delete(0, boundaryIndex + 1)
                                        searchIndex = 0
                                        
                                        val cleanText = com.app.assistant.util.MarkdownUtils.markdownToPlainText(sentence).trim()
                                        if (cleanText.isNotEmpty()) {
                                            val queueMode = if (isFirstSentence) 0 else 1
                                            isFirstSentence = false
                                            speakResponse(cleanText, queueMode)
                                        }
                                    } else {
                                        break
                                    }
                                }
                            }
                        }
                    }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                val idx = chatList.indexOfFirst { it.id == loadingItemId }
                if (idx != -1) {
                    val stoppedText = fullResponse.ifBlank { "Generation cancelled." }
                    chatList.set(idx, chatList[idx].copy(text = stoppedText, isLoading = false, isStreaming = false))
                }
                conversationStateMachine.onProcessingComplete(willSpeak = false)
                throw ce
            } catch (e: Exception) {
                com.app.assistant.common.RedactingLogger.e("MainViewModel", "Streaming error", e)
                fullResponse = "Error occurred while streaming response."
            } finally {
                _isGenerating.value = false
            }

            val index = chatList.indexOfFirst { it.id == loadingItemId }
            if (index != -1) {
                val item = chatList[index].copy(
                    text = fullResponse,
                    isMe = false,
                    isLoading = false,
                    isStreaming = false,
                    category = category.name
                )
                chatList.set(index, item)
            } else {
                addConversationItem(fullResponse, false, category)
            }

            if (chatList.size <= 2) {
                loadGroup()
            }

            if (speak) {
                val remainingText = speakBuffer.toString().trim()
                if (remainingText.isNotEmpty()) {
                    val cleanText = com.app.assistant.util.MarkdownUtils.markdownToPlainText(remainingText).trim()
                    if (cleanText.isNotEmpty()) {
                        val queueMode = if (isFirstSentence) 0 else 1
                        speakResponse(cleanText, queueMode)
                    } else {
                        conversationStateMachine.onProcessingComplete(willSpeak = false)
                    }
                } else {
                    conversationStateMachine.onProcessingComplete(willSpeak = false)
                }
            } else {
                conversationStateMachine.onProcessingComplete(willSpeak = false)
            }
        }
    }

    private fun findSentenceBoundary(buffer: StringBuilder, startIndex: Int): Int {
        val len = buffer.length
        for (i in startIndex until len) {
            val c = buffer[i]
            if (c == '\n' || c == '\r') {
                return i
            }
            if (c == '.' || c == '?' || c == '!') {
                if (i + 1 < len) {
                    val nextChar = buffer[i + 1]
                    if (nextChar.isWhitespace()) {
                        if (c == '.') {
                            if (isAbbreviationOrDecimal(buffer, i)) {
                                continue
                            }
                        }
                        return i
                    }
                }
            }
        }
        return -1
    }

    private fun isAbbreviationOrDecimal(buffer: StringBuilder, dotIndex: Int): Boolean {
        var start = dotIndex - 1
        while (start >= 0 && buffer[start].isLetter()) {
            start--
        }
        val word = buffer.substring(start + 1, dotIndex).lowercase()
        val abbreviations = setOf(
            "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "eg", "ie", "vs", "etc", "st", "co",
            "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p",
            "q", "r", "s", "t", "u", "v", "w", "x", "y", "z"
        )
        return word in abbreviations
    }

    internal fun processResponse(
        response: String?,
        loadingItemId: Long,
        speak: Boolean,
        category: Category,
        contentURL: String = "",
        navigationURI: URI = URI(""),
    ) {
        response?.let {
            val index = chatList.indexOfFirst { item -> item.id == loadingItemId }
            if (index != -1) {
                chatList.removeAt(index)
            }
            addConversationItem(response, false, category, contentURL, navigationURI)
            if (speak) {
                val conversationTemp = Conversation(text = response, isMe = false)
                val answerToSpeak = com.app.assistant.util.MarkdownUtils.markdownToPlainText(conversationTemp.getActualAnswer())
                if (answerToSpeak.isNotBlank()) {
                    speakResponse(answerToSpeak)
                } else {
                    conversationStateMachine.onProcessingComplete(willSpeak = false)
                }
            } else {
                conversationStateMachine.onProcessingComplete(willSpeak = false)
            }
        }
    }

    internal fun addConversationItem(
        text: String,
        isUser: Boolean,
        category: Category,
        contentURL: String = "",
        navigationURI: URI = URI(""),
    ) {
        val conversation = Conversation(
            text = text,
            isMe = isUser,
            category = category.name,
            contentURL = contentURL,
            navigationURI = navigationURI,
        )
        chatList.add(conversation)
        if (chatList.size <= 2) {
            loadGroup()
        }
    }

    internal fun speakResponse(plaintext: String, queueMode: Int = 0) {
        viewModelScope.launch {
            _uiEvent.send(UIEvent.SpeakText(plaintext, queueMode))
        }
    }

    // Function to clear the conversation list
    fun clearBoxes() {
        lastStructuredIntent = null
        viewModelScope.launch {
            chatList.clearAll().join()
            loadGroup()
        }
    }

    // Function to start new chat
    fun newChat() {
        lastStructuredIntent = null
        viewModelScope.launch {
            chatList.clear()
            repository.currentGroupId = -1L
        }
    }

    fun deleteGroup(groupId: Long) {
        viewModelScope.launch {
            _isDeletingChat.value = true
            repository.deleteGroup(groupId)
            if (repository.currentGroupId == groupId) {
                chatList.clear()
                repository.currentGroupId = -1L
            }
            loadGroup()
            _isDeletingChat.value = false
        }
    }

    fun deleteMessage(index: Int) {
        if (index != null) {
            chatList.removeAt(index)
        }
    }

    fun startSpeechRecognition() {
        viewModelScope.launch {
            _uiEvent.send(UIEvent.StartSpeechRecognition)
        }
    }

    fun stopSpeechRecognition() {
        viewModelScope.launch {
            _uiEvent.send(UIEvent.StopSpeechRecognition)
        }
        _isListening.value = false
        _isMicReady.value = false
    }

    fun applyQuickActionShortcut(shortcut: QuickActionShortcut) {
        _question.value = shortcut.sampleCommand
    }

    fun onWakePhraseDetected(
        sessionId: Long = conversationStateMachine.currentSessionId(),
        matchMethod: String = "wake"
    ) {
        val accepted = conversationStateMachine.onWakePhraseDetected(sessionId)
        if (!accepted && sessionId != 0L) {
            com.app.assistant.common.RedactingLogger.i(
                "MainViewModel",
                "Ignored duplicate/stale wake phrase callback (session=$sessionId)."
            )
            return
        }
        _question.value = ""
        _isListening.value = false
        _isVoiceProcessing.value = false
        _audioAmplitude.value = 0f
        isWakePhraseRestartPending = true
        com.app.assistant.common.RedactingLogger.i(
            "MainViewModel",
            "onWakePhraseDetected method=$matchMethod session=$sessionId -> RestartCommandListening (LLM skipped)."
        )
        triggerToast("Listening for your command...")
        viewModelScope.launch {
            _uiEvent.send(UIEvent.RestartCommandListening(fromWakePhrase = true, delayMs = 250L))
        }
    }

    fun handleEmptySpeechResult(sessionId: Long): com.app.assistant.voice.RecoveryAction {
        val action = conversationStateMachine.onEmptyResult(sessionId)
        _isListening.value = false
        _isVoiceProcessing.value = false
        _audioAmplitude.value = 0f
        if (action is com.app.assistant.voice.RecoveryAction.RetryCommandListening) {
            isWakePhraseRestartPending = true
            com.app.assistant.common.RedactingLogger.i(
                "MainViewModel",
                "Empty result after wake phrase -> bounded retry #${action.attempt}."
            )
            triggerToast("Listening for your command...")
        }
        return action
    }

    fun handleSpeechError(
        sessionId: Long,
        errorCode: Int,
        isHandsFree: Boolean
    ): com.app.assistant.voice.RecoveryAction {
        _isListening.value = false
        _isVoiceProcessing.value = false
        _isMicReady.value = false
        _audioAmplitude.value = 0f
        val retriable = isHandsFree || com.app.assistant.voice.VoiceErrorMapper.isRetriableInHandsFree(errorCode)
        val action = conversationStateMachine.onRecognitionError(sessionId, retriable)
        if (action is com.app.assistant.voice.RecoveryAction.RetryCommandListening) {
            isWakePhraseRestartPending = true
            com.app.assistant.common.RedactingLogger.i(
                "MainViewModel",
                "Error code=$errorCode after wake phrase -> bounded retry #${action.attempt}."
            )
        }
        return action
    }

    fun onSpeechRecognized(
        recognizedText: String,
        sessionId: Long = conversationStateMachine.currentSessionId()
    ) {
        val route = com.app.assistant.voice.AssistantCommandRouter.route(
            rawInput = recognizedText,
            hasActiveLockState = lockState != LockState.None,
            hasAttachments = _selectedAttachments.value.isNotEmpty(),
            previousIntent = lastStructuredIntent
        )
        com.app.assistant.common.RedactingLogger.i(
            "MainViewModel",
            "onSpeechRecognized session=$sessionId route=${route::class.simpleName} len=${recognizedText.length}"
        )
        when (route) {
            is com.app.assistant.voice.CommandRouteDecision.ActivateWakeWord -> {
                onWakePhraseDetected(sessionId = sessionId, matchMethod = route.matchMethod)
            }
            is com.app.assistant.voice.CommandRouteDecision.IgnoreEmpty -> {
                handleEmptySpeechResult(sessionId)
            }
            is com.app.assistant.voice.CommandRouteDecision.RunLocalIntent -> {
                if (!conversationStateMachine.onCommandAccepted(sessionId)) return
                _question.value = route.cleanText
                processQuestion(speak = true)
            }
            is com.app.assistant.voice.CommandRouteDecision.NeedsAiOrClassifier -> {
                if (!conversationStateMachine.onCommandAccepted(sessionId)) return
                _question.value = route.cleanText
                processQuestion(speak = true)
            }
        }
    }

    fun onSpeechRecognizedWithVision(
        recognizedText: String,
        speechStartTimestamp: Long,
        sessionId: Long = conversationStateMachine.currentSessionId()
    ) {
        val route = com.app.assistant.voice.AssistantCommandRouter.route(
            rawInput = recognizedText,
            hasActiveLockState = lockState != LockState.None,
            hasAttachments = _selectedAttachments.value.isNotEmpty(),
            previousIntent = lastStructuredIntent
        )
        com.app.assistant.common.RedactingLogger.i(
            "MainViewModel",
            "onSpeechRecognizedWithVision session=$sessionId route=${route::class.simpleName} len=${recognizedText.length}"
        )
        when (route) {
            is com.app.assistant.voice.CommandRouteDecision.ActivateWakeWord -> {
                onWakePhraseDetected(sessionId = sessionId, matchMethod = route.matchMethod)
                return
            }
            is com.app.assistant.voice.CommandRouteDecision.IgnoreEmpty -> {
                handleEmptySpeechResult(sessionId)
                return
            }
            is com.app.assistant.voice.CommandRouteDecision.RunLocalIntent,
            is com.app.assistant.voice.CommandRouteDecision.NeedsAiOrClassifier -> {
                if (!conversationStateMachine.onCommandAccepted(sessionId)) return
            }
        }
        val cleanText = when (route) {
            is com.app.assistant.voice.CommandRouteDecision.RunLocalIntent -> route.cleanText
            is com.app.assistant.voice.CommandRouteDecision.NeedsAiOrClassifier -> route.cleanText
            else -> recognizedText
        }
        viewModelScope.launch(Dispatchers.IO) {
            val optimalFrame = com.app.assistant.camera.VisualBufferManager.getOptimalFrame(speechStartTimestamp)
            if (optimalFrame != null) {
                val attachment = saveFrameAsAttachment(optimalFrame.jpegBytes)
                withContext(Dispatchers.Main) {
                    if (attachment != null) {
                        _selectedAttachments.value = listOf(attachment)
                    }
                    _question.value = cleanText
                    processQuestion(speak = true)
                }
            } else {
                withContext(Dispatchers.Main) {
                    _question.value = cleanText
                    processQuestion(speak = true)
                }
            }
        }
    }

    private fun saveFrameAsAttachment(jpegBytes: ByteArray): com.app.assistant.model.Attachment? {
        return try {
            val context = getApplication<Application>().applicationContext
            val fileName = "vision_frame_${System.currentTimeMillis()}.jpg"
            val mimeType = "image/jpeg"
            val (encryptedBytes, iv) = com.app.assistant.db.EncryptionUtil.encryptFile(jpegBytes)

            val attachmentsDir = java.io.File(context.filesDir, "attachments")
            if (!attachmentsDir.exists()) {
                attachmentsDir.mkdirs()
            }

            val targetFile = java.io.File(attachmentsDir, "file_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}.enc")
            targetFile.writeBytes(encryptedBytes)

            com.app.assistant.model.Attachment(
                filePath = targetFile.absolutePath,
                mimeType = mimeType,
                fileName = fileName,
                iv = iv
            )
        } catch (e: Exception) {
            com.app.assistant.common.RedactingLogger.e("MainViewModel", "Failed to save vision frame as attachment", e)
            null
        }
    }

    fun onSpeechPartialResult(recognizedText: String) {
        _question.value = recognizedText
    }

    internal fun triggerToast(message: String) {
        viewModelScope.launch {
            _showToastEvent.emit(message)
        }
    }

    internal fun clearLockStateData() {
        if (lockState is LockState.LockAlarm) {
            (lockState as LockState.LockAlarm).day = null
        }
    }

    private fun hasActiveNetwork(): Boolean {
        return try {
            val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    override fun onCleared() {
        stopSecurityVoiceCapture()
        clearPendingSecurityState()
        super.onCleared()
        shutdownResources()
    }
}
