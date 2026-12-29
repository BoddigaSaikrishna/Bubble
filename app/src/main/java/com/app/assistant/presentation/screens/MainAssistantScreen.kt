package com.app.assistant.presentation.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwitchCamera
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.domain.MicPrivacyState
import com.app.assistant.domain.QuickActionShortcut
import com.app.assistant.domain.VoiceAuthBadgeState
import com.app.assistant.model.Conversation
import com.app.assistant.model.Group
import com.app.assistant.presentation.components.ActionConfirmationDialog
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyMicPrivacyPill
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.QuickActionChip
import com.app.assistant.presentation.components.SecurityAuthorizationDialog
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.ui.screen.CameraPreviewContainer
import com.app.assistant.ui.screen.ClearChatDialog
import com.app.assistant.ui.screen.ConversationItem
import com.app.assistant.ui.screen.CustomUiDragHandle
import com.app.assistant.ui.screen.DeleteMessageDialog
import com.app.assistant.ui.screen.HandsFreeBar
import com.app.assistant.ui.screen.UserInputField
import com.app.assistant.viewmodel.MainViewModel
import com.app.assistant.viewmodel.SettingsViewModel
import com.app.assistant.viewmodel.cancelPendingSecurityAction
import com.app.assistant.viewmodel.confirmPendingAction
import com.app.assistant.viewmodel.refreshPendingChallengePhrase
import com.app.assistant.viewmodel.requestBiometricForPendingAction
import com.app.assistant.viewmodel.startPendingVoiceVerification
import com.app.assistant.viewmodel.stopPendingVoiceVerificationAndEvaluate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/**
 * Primary futuristic BUBBLY assistant experience featuring the glowing central orb,
 * live status, voice/mic controls, live transcript, recent history, quick actions, and settings/security access.
 */
@Composable
fun MainAssistantScreen(
    mainViewModel: MainViewModel,
    settingsViewModel: SettingsViewModel,
    onToggleVisionMode: () -> Unit,
    onToggleScreenMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAiProviderConfig: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val isCustomUI by mainViewModel.isCustomUI.collectAsState()
    val isCustomUIHalfPage by mainViewModel.isCustomUIHalfPage.collectAsState()
    val isVisionModeActive by mainViewModel.isVisionModeActive.collectAsState()
    val isScreenModeActive by mainViewModel.isScreenModeActive.collectAsState()
    val groupList by mainViewModel.groupList.collectAsState(initial = emptyList())
    val chatList = mainViewModel.chatList
    val isSpeaking by mainViewModel.isSpeaking.collectAsState()
    val isGenerating by mainViewModel.isGenerating.collectAsState()
    val isListening by mainViewModel.isListening.collectAsState()
    val isVoiceProcessing by mainViewModel.isVoiceProcessing.collectAsState()
    val isHandsFree by mainViewModel.isHandsFreeModeActive.collectAsState()
    val isMicMuted by mainViewModel.isMicMuted.collectAsState()
    val isMicReady by mainViewModel.isMicReady.collectAsState()
    val question by mainViewModel.question.collectAsState()
    val audioAmplitude by mainViewModel.audioAmplitude.collectAsState()
    val isDeletingChat by mainViewModel.isDeletingChat.collectAsState()
    val selectedAttachments by mainViewModel.selectedAttachments.collectAsState()
    val isTranslationEnabled by settingsViewModel.isTranslationEnabled.collectAsState()

    val assistantStatus by mainViewModel.assistantStatus.collectAsState()
    val micPrivacyState by mainViewModel.micPrivacyState.collectAsState()
    val isVoiceEnrolled by settingsViewModel.isVoiceProfileEnrolled.collectAsState()
    val lockoutRemaining by settingsViewModel.lockoutRemainingSeconds.collectAsState()
    val ownerName by settingsViewModel.ownerDisplayName.collectAsState()
    val activeAuthChallenge by mainViewModel.activeAuthChallenge.collectAsState()
    val biometricPromptState by mainViewModel.biometricPromptState.collectAsState()
    val activeConfirmationRequest by mainViewModel.activeConfirmationRequest.collectAsState()
    val pendingAttachmentConsent by mainViewModel.pendingAttachmentConsent.collectAsState()

    val securityMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            mainViewModel.startPendingVoiceVerification()
        } else {
            Toast.makeText(context, "Microphone permission is required for owner voice verification.", Toast.LENGTH_SHORT).show()
        }
    }

    val voiceAuthBadge = remember(isVoiceEnrolled, lockoutRemaining) {
        when {
            lockoutRemaining > 0L -> VoiceAuthBadgeState.LOCKED_OUT
            isVoiceEnrolled -> VoiceAuthBadgeState.ENROLLED_READY
            else -> VoiceAuthBadgeState.NOT_ENROLLED
        }
    }

    val isImageSupported = remember { mainViewModel.settingsRepository.getIsImageSupported() }
    val isAudioSupported = remember { mainViewModel.settingsRepository.getIsAudioSupported() }
    val isVideoSupported = remember { mainViewModel.settingsRepository.getIsVideoSupported() }
    val isDocumentSupported = remember { mainViewModel.settingsRepository.getIsDocumentSupported() }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { mainViewModel.addSelectedAttachment(it) }
    }

    var tempCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            tempCameraUri?.let { mainViewModel.addSelectedAttachment(it) }
        }
    }

    fun launchCamera() {
        try {
            val file = File(context.cacheDir, "camera_capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            tempCameraUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(context, "Failed to launch camera", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera()
        else Toast.makeText(context, "Camera permission is required to take photos", Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(Unit) {
        settingsViewModel.refreshSecurityState()
        mainViewModel.showToastEvent.collectLatest { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    var selectedItemIndex by remember { mutableStateOf<Int?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showDeleteMessageDialog by remember { mutableStateOf(false) }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val backPressedDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp

    val mainBody: @Composable () -> Unit = {
        BubblyAssistantBody(
            isCustomUI = isCustomUI,
            isCustomUIHalfPage = isCustomUIHalfPage,
            ownerName = ownerName,
            assistantStatus = assistantStatus,
            micPrivacyState = micPrivacyState,
            voiceAuthBadge = voiceAuthBadge,
            audioAmplitude = audioAmplitude,
            chatList = chatList,
            groupList = groupList,
            question = question,
            isSpeaking = isSpeaking,
            isGenerating = isGenerating,
            isListening = isListening,
            isVoiceProcessing = isVoiceProcessing,
            isMicReady = isMicReady,
            isHandsFree = isHandsFree,
            isMicMuted = isMicMuted,
            isVisionModeActive = isVisionModeActive,
            isScreenModeActive = isScreenModeActive,
            isTranslationEnabled = isTranslationEnabled,
            selectedItemIndex = selectedItemIndex,
            selectedAttachments = selectedAttachments,
            isImageSupported = isImageSupported,
            isAudioSupported = isAudioSupported,
            isVideoSupported = isVideoSupported,
            isDocumentSupported = isDocumentSupported,
            quickActions = mainViewModel.quickActionShortcuts,
            onSelectItemIndex = { selectedItemIndex = it },
            onOpenDrawer = { scope.launch { drawerState.open() } },
            onOpenSettings = onOpenSettings,
            onOpenSecurity = onOpenSecurity,
            onOpenVoiceEnrollment = onOpenVoiceEnrollment,
            onOpenHistory = onOpenHistory,
            onSelectGroup = { mainViewModel.loadMessagesFromGroup(it) },
            onNewChat = { mainViewModel.newChat() },
            onClearChatRequest = { showClearDialog = true },
            onCopySelected = {
                selectedItemIndex?.let { idx ->
                    val text = chatList.getOrNull(idx)?.text.orEmpty()
                    clipboardManager.setText(AnnotatedString(text))
                    selectedItemIndex = null
                }
            },
            onDeleteSelectedRequest = { showDeleteMessageDialog = true },
            onOrbClick = {
                when {
                    isSpeaking -> mainViewModel.stopTextToSpeech()
                    isListening -> mainViewModel.stopSpeechRecognition()
                    else -> mainViewModel.startSpeechRecognition()
                }
            },
            onQuestionChange = { mainViewModel.setQuestion(it) },
            onStartListening = { mainViewModel.startSpeechRecognition() },
            onStopSpeaking = { mainViewModel.stopTextToSpeech() },
            onStopGenerating = { mainViewModel.cancelActiveGeneration() },
            onProcessQuestion = { fm, kc, isVoice -> mainViewModel.processQuestion(fm, kc, isVoice) },
            onRemoveAttachment = { mainViewModel.removeSelectedAttachment(it) },
            onAttachClick = { type ->
                if (type == "camera") {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        launchCamera()
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                } else {
                    pickerLauncher.launch(type)
                }
            },
            onToggleHandsFree = { mainViewModel.toggleHandsFreeMode() },
            onExitHandsFree = { mainViewModel.setHandsFreeModeActive(false) },
            onToggleMicMute = { mainViewModel.toggleMicMute() },
            onToggleVisionMode = onToggleVisionMode,
            onToggleScreenMode = onToggleScreenMode,
            onQuickActionClick = { shortcut -> mainViewModel.applyQuickActionShortcut(shortcut) },
            onDragExpand = { mainViewModel.expandToFullScreen() }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isCustomUI,
        drawerContent = {
            if (!isCustomUI) {
                BubblyDrawerContent(
                    ownerName = ownerName,
                    groupList = groupList,
                    isDeletingChat = isDeletingChat,
                    onGroupClick = {
                        mainViewModel.loadMessagesFromGroup(it)
                        scope.launch { drawerState.close() }
                    },
                    onNewChatClick = {
                        mainViewModel.newChat()
                        scope.launch { drawerState.close() }
                    },
                    onOpenHistory = {
                        scope.launch { drawerState.close() }
                        onOpenHistory()
                    },
                    onOpenVoiceEnrollment = {
                        scope.launch { drawerState.close() }
                        onOpenVoiceEnrollment()
                    },
                    onOpenSecurity = {
                        scope.launch { drawerState.close() }
                        onOpenSecurity()
                    },
                    onOpenAiConfig = {
                        scope.launch { drawerState.close() }
                        onOpenAiProviderConfig()
                    },
                    onOpenPermissions = {
                        scope.launch { drawerState.close() }
                        onOpenPermissions()
                    },
                    onOpenSettings = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    }
                )
            }
        }
    ) {
        if (isCustomUI) {
            var tapped by remember { mutableStateOf(false) }
            val scrimAlpha by animateFloatAsState(
                targetValue = if (tapped) 0f else 0.45f,
                animationSpec = tween(120),
                label = "scrimAlpha",
                finishedListener = { if (tapped) backPressedDispatcher?.onBackPressed() }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .imePadding()
                    .animateContentSize()
                    .clickable(enabled = !tapped) { tapped = true },
                contentAlignment = Alignment.BottomCenter
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(screenHeight * 0.56f)
                        .padding(14.dp)
                        .clickable(enabled = !isCustomUIHalfPage) {
                            if (isCustomUIHalfPage) backPressedDispatcher?.onBackPressed()
                        },
                    shape = RoundedCornerShape(26.dp),
                    color = BubblyColors.MidnightNavy,
                    border = BorderStroke(1.dp, BubblyColors.GlassBorder)
                ) {
                    mainBody()
                }
            }
        } else {
            BubblyBackground {
                mainBody()
            }
        }
    }

    if (showClearDialog) {
        ClearChatDialog(
            onConfirm = {
                mainViewModel.clearBoxes()
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false }
        )
    }

    if (showDeleteMessageDialog) {
        DeleteMessageDialog(
            onConfirm = {
                selectedItemIndex?.let { mainViewModel.deleteMessage(it) }
                showDeleteMessageDialog = false
                selectedItemIndex = null
            },
            onDismiss = {
                showDeleteMessageDialog = false
                selectedItemIndex = null
            }
        )
    }

    activeAuthChallenge?.let { challenge ->
        SecurityAuthorizationDialog(
            challenge = challenge,
            biometricState = biometricPromptState,
            onStartVoiceVerification = {
                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    mainViewModel.startPendingVoiceVerification()
                } else {
                    securityMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStopVoiceVerification = {
                mainViewModel.stopPendingVoiceVerificationAndEvaluate()
                settingsViewModel.refreshSecurityState()
            },
            onRefreshChallengePhrase = { mainViewModel.refreshPendingChallengePhrase() },
            onUseBiometric = { mainViewModel.requestBiometricForPendingAction() },
            onOpenVoiceEnrollment = onOpenVoiceEnrollment,
            onCancel = {
                mainViewModel.cancelPendingSecurityAction()
                settingsViewModel.refreshSecurityState()
            }
        )
    }

    activeConfirmationRequest?.let { pendingRequest ->
        ActionConfirmationDialog(
            request = pendingRequest,
            onConfirm = { mainViewModel.confirmPendingAction() },
            onCancel = { mainViewModel.cancelPendingSecurityAction() }
        )
    }

    pendingAttachmentConsent?.let { consent ->
        AttachmentUploadConsentDialog(
            consent = consent,
            onConfirm = { approvedIds -> mainViewModel.resolvePendingAttachmentConsent(approvedIds) },
            onSendTextOnly = { mainViewModel.resolvePendingAttachmentConsent(emptySet()) },
            onCancel = { mainViewModel.cancelPendingAttachmentConsent() }
        )
    }

    BackHandler(enabled = selectedItemIndex != null || drawerState.isOpen) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            selectedItemIndex = null
        }
    }
}

@Composable
private fun AttachmentUploadConsentDialog(
    consent: com.app.assistant.ai.PendingAttachmentConsent,
    onConfirm: (Set<Long>) -> Unit,
    onSendTextOnly: () -> Unit,
    onCancel: () -> Unit
) {
    // Default deny: every attachment starts unchecked.
    val checkedIds = remember(consent) {
        androidx.compose.runtime.mutableStateMapOf<Long, Boolean>().apply {
            consent.attachments.forEach { put(it.id, false) }
        }
    }
    val selectedIds = checkedIds.entries.filter { it.value }.map { it.key }.toSet()

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = BubblyColors.DeepCard,
        title = {
            Text(
                text = "Upload to ${consent.targetProviderName}?",
                color = BubblyColors.TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Select which files may be decrypted and sent externally. Nothing is uploaded unless you check it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = BubblyColors.TextSecondary
                )
                consent.attachments.forEach { att ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { checkedIds[att.id] = !(checkedIds[att.id] ?: false) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Checkbox(
                            checked = checkedIds[att.id] ?: false,
                            onCheckedChange = { checkedIds[att.id] = it }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = att.fileName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = BubblyColors.TextPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = att.mimeType,
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = selectedIds.isNotEmpty(),
                onClick = { onConfirm(selectedIds) }
            ) {
                Text("Upload (${selectedIds.size}) & Send", color = if (selectedIds.isNotEmpty()) BubblyColors.NeonCyan else BubblyColors.TextSecondary)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                androidx.compose.material3.TextButton(onClick = onSendTextOnly) {
                    Text("Text Only", color = BubblyColors.AmberWarning)
                }
                androidx.compose.material3.TextButton(onClick = onCancel) {
                    Text("Cancel", color = BubblyColors.TextSecondary)
                }
            }
        }
    )
}

@Composable
private fun BubblyAssistantBody(
    isCustomUI: Boolean,
    isCustomUIHalfPage: Boolean,
    ownerName: String,
    assistantStatus: AssistantStatus,
    micPrivacyState: MicPrivacyState,
    voiceAuthBadge: VoiceAuthBadgeState,
    audioAmplitude: Float,
    chatList: List<Conversation>,
    groupList: List<Group>,
    question: String,
    isSpeaking: Boolean,
    isGenerating: Boolean,
    isListening: Boolean,
    isVoiceProcessing: Boolean,
    isMicReady: Boolean,
    isHandsFree: Boolean,
    isMicMuted: Boolean,
    isVisionModeActive: Boolean,
    isScreenModeActive: Boolean,
    isTranslationEnabled: Boolean,
    selectedItemIndex: Int?,
    selectedAttachments: List<com.app.assistant.model.Attachment>,
    isImageSupported: Boolean,
    isAudioSupported: Boolean,
    isVideoSupported: Boolean,
    isDocumentSupported: Boolean,
    quickActions: List<QuickActionShortcut>,
    onSelectItemIndex: (Int?) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onOpenHistory: () -> Unit,
    onSelectGroup: (Long) -> Unit,
    onNewChat: () -> Unit,
    onClearChatRequest: () -> Unit,
    onCopySelected: () -> Unit,
    onDeleteSelectedRequest: () -> Unit,
    onOrbClick: () -> Unit,
    onQuestionChange: (String) -> Unit,
    onStartListening: () -> Unit,
    onStopSpeaking: () -> Unit,
    onStopGenerating: () -> Unit,
    onProcessQuestion: (androidx.compose.ui.focus.FocusManager, androidx.compose.ui.platform.SoftwareKeyboardController, Boolean) -> Unit,
    onRemoveAttachment: (com.app.assistant.model.Attachment) -> Unit,
    onAttachClick: (String) -> Unit,
    onToggleHandsFree: () -> Unit,
    onExitHandsFree: () -> Unit,
    onToggleMicMute: () -> Unit,
    onToggleVisionMode: () -> Unit,
    onToggleScreenMode: () -> Unit,
    onQuickActionClick: (QuickActionShortcut) -> Unit,
    onDragExpand: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scrollState = rememberLazyListState()
    var lensFacing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }

    val lastItem = chatList.lastOrNull()
    LaunchedEffect(chatList.size, lastItem?.text, lastItem?.isStreaming, lastItem?.isLoading) {
        if (chatList.isNotEmpty()) {
            val lastIndex = chatList.size - 1
            if (lastItem?.isStreaming == true) {
                scrollState.scrollToItem(lastIndex)
            } else {
                delay(40)
                scrollState.animateScrollToItem(lastIndex)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .let { if (!isCustomUI) it.statusBarsPadding().navigationBarsPadding() else it }
    ) {
        val isCompactWidth = maxWidth < 600.dp

        Column(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
                .align(Alignment.Center)
        ) {
            if (isCustomUI && !isCustomUIHalfPage) {
                CustomUiDragHandle(onDragEnd = onDragExpand)
            }

            // 1. Top Bar: BUBBLY Logo + Mic Privacy Indicator + Security + Settings
            if (!isCustomUI) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Open menu",
                            tint = BubblyColors.TextPrimary
                        )
                    }

                    BubblyOrb(
                        status = assistantStatus,
                        audioAmplitude = audioAmplitude,
                        size = 34.dp,
                        onClick = onOrbClick
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "BUBBLY",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.5.sp
                            ),
                            color = BubblyColors.TextPrimary,
                            maxLines = 1
                        )
                        Text(
                            text = assistantStatus.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = BubblyColors.NeonCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    BubblyMicPrivacyPill(
                        micState = micPrivacyState,
                        onClick = {
                            if (isHandsFree || isListening) onToggleMicMute() else onStartListening()
                        }
                    )

                    if (selectedItemIndex != null) {
                        IconButton(onClick = onCopySelected) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = BubblyColors.NeonCyan)
                        }
                        IconButton(onClick = onDeleteSelectedRequest) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = BubblyColors.CrimsonAlert)
                        }
                    } else {
                        if (chatList.isNotEmpty()) {
                            IconButton(onClick = onClearChatRequest) {
                                Icon(Icons.Default.RestartAlt, contentDescription = "Clear chat", tint = BubblyColors.TextSecondary)
                            }
                        }
                        IconButton(onClick = onOpenHistory) {
                            Icon(Icons.Default.History, contentDescription = "History", tint = BubblyColors.TextSecondary)
                        }
                        IconButton(onClick = onOpenSecurity) {
                            Icon(Icons.Default.Shield, contentDescription = "Security", tint = BubblyColors.NeonCyan)
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = BubblyColors.TextPrimary)
                        }
                    }
                }
            }

            // 2. Central Vision Camera Feed OR Orb + Transcript Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (isVisionModeActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp)
                    ) {
                        CameraPreviewContainer(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(20.dp)),
                            lensFacing = lensFacing
                        )
                        IconButton(
                            onClick = {
                                lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                    CameraSelector.LENS_FACING_FRONT
                                } else {
                                    CameraSelector.LENS_FACING_BACK
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(14.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwitchCamera,
                                contentDescription = "Switch Camera",
                                tint = Color.White
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Hero Orb & Status Section
                        val showLargeOrb = chatList.isEmpty() && !isCustomUI
                        if (showLargeOrb) {
                            Spacer(modifier = Modifier.height(10.dp))
                            BubblyOrb(
                                status = assistantStatus,
                                audioAmplitude = audioAmplitude,
                                size = if (isCompactWidth) 168.dp else 192.dp,
                                onClick = onOrbClick
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BubblyStatusPill(
                                    text = assistantStatus.label,
                                    color = statusColorFor(assistantStatus),
                                    icon = Icons.Default.Mic
                                )
                                BubblyStatusPill(
                                    text = voiceAuthBadge.title,
                                    color = if (voiceAuthBadge == VoiceAuthBadgeState.ENROLLED_READY) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                                    icon = Icons.Default.Shield,
                                    modifier = Modifier.clickable {
                                        if (voiceAuthBadge == VoiceAuthBadgeState.NOT_ENROLLED) {
                                            onOpenVoiceEnrollment()
                                        } else {
                                            onOpenSecurity()
                                        }
                                    }
                                )
                            }
                            if (isSpeaking) {
                                Spacer(modifier = Modifier.height(8.dp))
                                BubblyStatusPill(
                                    text = "Stop Speaking",
                                    color = BubblyColors.CrimsonAlert,
                                    icon = Icons.Default.Stop,
                                    modifier = Modifier.clickable { onStopSpeaking() }
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))

                            // Welcome & Live Partial Transcript Card
                            BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                                Text(
                                    text = if (isListening && question.isNotBlank()) {
                                        "\"$question\""
                                    } else {
                                        "Hello, $ownerName. How can BUBBLY help today?"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BubblyColors.TextPrimary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (isListening) {
                                        "Listening live... speak a command or question."
                                    } else {
                                        "Tap the orb or microphone to speak, or select a quick action below."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BubblyColors.TextSecondary
                                )
                            }

                            if (groupList.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Recent Conversations",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = BubblyColors.TextSecondary
                                    )
                                    Text(
                                        text = "See all",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = BubblyColors.NeonCyan,
                                        modifier = Modifier.clickable { onOpenHistory() }
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(groupList.take(5), key = { it.groupId }) { group ->
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = BubblyColors.DeepCard,
                                            border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.6f)),
                                            modifier = Modifier.clickable { onSelectGroup(group.groupId) }
                                        ) {
                                            Text(
                                                text = group.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = BubblyColors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .widthIn(max = 180.dp)
                                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                        } else {
                            // Compact Status Strip + Scrollable Transcript
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BubblyStatusPill(
                                    text = assistantStatus.label,
                                    color = statusColorFor(assistantStatus),
                                    icon = Icons.Default.Mic
                                )
                                if (isGenerating) {
                                    BubblyStatusPill(
                                        text = "Stop Generating",
                                        color = BubblyColors.AmberWarning,
                                        icon = Icons.Default.Stop,
                                        modifier = Modifier.clickable { onStopGenerating() }
                                    )
                                } else if (isSpeaking) {
                                    BubblyStatusPill(
                                        text = "Stop Speaking",
                                        color = BubblyColors.CrimsonAlert,
                                        icon = Icons.Default.Stop,
                                        modifier = Modifier.clickable { onStopSpeaking() }
                                    )
                                }
                                BubblyStatusPill(
                                    text = voiceAuthBadge.title,
                                    color = if (voiceAuthBadge == VoiceAuthBadgeState.ENROLLED_READY) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                                    icon = Icons.Default.Shield,
                                    modifier = Modifier.clickable { onOpenSecurity() }
                                )
                            }

                            if (isListening && question.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = BubblyColors.ElectricBlue.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, BubblyColors.NeonCyan.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "Live: \"$question\"",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = BubblyColors.NeonCyan,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(vertical = 8.dp),
                                state = scrollState
                            ) {
                                itemsIndexed(chatList) { index, conversation ->
                                    ConversationItem(
                                        conversation = conversation,
                                        index = index,
                                        isSelected = index == selectedItemIndex,
                                        onLongClick = { newIdx ->
                                            onSelectItemIndex(if (selectedItemIndex == newIdx) null else newIdx)
                                        },
                                        isTranslateEnabled = isTranslationEnabled
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Quick Action Shortcuts Row
            if (!isHandsFree && !isCustomUIHalfPage) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(quickActions, key = { it.id }) { shortcut ->
                        QuickActionChip(
                            shortcut = shortcut,
                            icon = shortcutIcon(shortcut.iconName),
                            onClick = { onQuickActionClick(shortcut) }
                        )
                    }
                }
            }

            // 4. Bottom Voice / Text Control Bar
            AnimatedContent(
                targetState = isHandsFree,
                transitionSpec = {
                    (slideInVertically(tween(260)) { it } + fadeIn(tween(260)))
                        .togetherWith(slideOutVertically(tween(260)) { it } + fadeOut(tween(260)))
                },
                label = "BottomControlTransition",
                modifier = Modifier.fillMaxWidth()
            ) { handsFreeActive ->
                if (handsFreeActive) {
                    HandsFreeBar(
                        isSpeaking = isSpeaking,
                        isListening = isListening,
                        audioAmplitude = audioAmplitude,
                        isThinking = isVoiceProcessing || chatList.any { it.isLoading || it.isStreaming },
                        isMicReady = isMicReady,
                        onExitHandsFree = onExitHandsFree,
                        isMuted = isMicMuted,
                        onToggleMute = onToggleMicMute,
                        isVisionModeActive = isVisionModeActive,
                        onToggleVisionMode = onToggleVisionMode,
                        isScreenModeActive = isScreenModeActive,
                        onToggleScreenMode = onToggleScreenMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                } else if (keyboardController != null) {
                    UserInputField(
                        focusManager = focusManager,
                        keyboardController = keyboardController,
                        isSpeaking = isSpeaking,
                        isListening = isListening,
                        question = question,
                        onQuestionChange = onQuestionChange,
                        onStopSpeaking = onStopSpeaking,
                        onStartListening = onStartListening,
                        onProcessQuestion = onProcessQuestion,
                        selectedAttachments = selectedAttachments,
                        onRemoveAttachment = onRemoveAttachment,
                        onAttachClick = onAttachClick,
                        isImageSupported = isImageSupported,
                        isAudioSupported = isAudioSupported,
                        isVideoSupported = isVideoSupported,
                        isDocumentSupported = isDocumentSupported,
                        isHandsFree = isHandsFree,
                        onToggleHandsFree = onToggleHandsFree,
                        hasMessages = chatList.isNotEmpty()
                    )
                }
            }
        }
    }
}

@Composable
private fun BubblyDrawerContent(
    ownerName: String,
    groupList: List<Group>,
    isDeletingChat: Boolean,
    onGroupClick: (Long) -> Unit,
    onNewChatClick: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onOpenSecurity: () -> Unit,
    onOpenAiConfig: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSettings: () -> Unit
) {
    ModalDrawerSheet(
        drawerContainerColor = BubblyColors.MidnightNavy,
        drawerContentColor = BubblyColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                BubblyOrb(status = AssistantStatus.IDLE, size = 38.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "BUBBLY",
                        style = MaterialTheme.typography.titleLarge,
                        color = BubblyColors.TextPrimary
                    )
                    Text(
                        text = "Owner: $ownerName",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.NeonCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            DrawerMenuItem("New Conversation", Icons.Default.AddComment, onNewChatClick)
            DrawerMenuItem("Conversation History", Icons.Default.History, onOpenHistory)
            DrawerMenuItem("Voice Enrollment", Icons.Default.Apps, onOpenVoiceEnrollment)
            DrawerMenuItem("Security Settings", Icons.Default.Shield, onOpenSecurity)
            DrawerMenuItem("AI Provider Config", Icons.Default.WbSunny, onOpenAiConfig)
            DrawerMenuItem("Permissions & Integrations", Icons.Default.NotificationsActive, onOpenPermissions)
            DrawerMenuItem("Assistant Settings", Icons.Default.Settings, onOpenSettings)

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = BubblyColors.GlassBorder.copy(alpha = 0.5f)
            )

            Text(
                text = "Recent Threads",
                style = MaterialTheme.typography.labelLarge,
                color = BubblyColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(groupList.take(15), key = { it.groupId }) { group ->
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = group.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        selected = false,
                        onClick = { if (!isDeletingChat) onGroupClick(group.groupId) },
                        colors = NavigationDrawerItemDefaults.colors(
                            unselectedContainerColor = Color.Transparent,
                            unselectedTextColor = BubblyColors.TextSecondary
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerMenuItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, contentDescription = label, tint = BubblyColors.NeonCyan) },
        selected = false,
        onClick = onClick,
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = Color.Transparent,
            unselectedTextColor = BubblyColors.TextPrimary
        )
    )
}

private fun statusColorFor(status: AssistantStatus): Color = when (status) {
    AssistantStatus.IDLE -> BubblyColors.ElectricBlue
    AssistantStatus.WAKE_WORD_ARMED -> BubblyColors.NeonCyan
    AssistantStatus.LISTENING -> BubblyColors.EmeraldSuccess
    AssistantStatus.AUTHENTICATING -> BubblyColors.AmberWarning
    AssistantStatus.THINKING -> BubblyColors.HyperViolet
    AssistantStatus.SPEAKING -> BubblyColors.NeonCyan
    AssistantStatus.BIOMETRIC_REQUIRED -> BubblyColors.AmberWarning
    AssistantStatus.LOCKED_OUT -> BubblyColors.CrimsonAlert
}

private fun shortcutIcon(name: String): ImageVector = when (name) {
    "call" -> Icons.Default.Call
    "sms" -> Icons.Default.Sms
    "alarm" -> Icons.Default.Alarm
    "remind" -> Icons.Default.NotificationsActive
    "weather" -> Icons.Default.WbSunny
    "navigate" -> Icons.Default.Directions
    "music" -> Icons.Default.MusicNote
    "apps" -> Icons.Default.Apps
    else -> Icons.Default.Mic
}
