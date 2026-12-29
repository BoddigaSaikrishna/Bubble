package com.app.assistant.presentation.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.app.assistant.R
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.speech.SttMode
import com.app.assistant.tts.TtsMode
import com.app.assistant.ui.screen.ModelDownloadCard
import com.app.assistant.ui.screen.QrScannerDialog
import com.app.assistant.ui.screen.SelectableOptionCard
import com.app.assistant.viewmodel.SettingsViewModel
import com.app.assistant.voice.WakeWordServiceState
import com.app.assistant.voice.WakeWordState
import org.json.JSONObject

/**
 * Assistant Settings hub providing navigation to specialized BUBBLY screens plus
 * live Speech-to-Text, Text-to-Speech, Wake-Word preference, and Owner Profile controls.
 */
@Composable
fun AssistantSettingsScreen(
    settingsViewModel: SettingsViewModel,
    onOpenSecuritySettings: () -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onOpenAiProviderConfig: () -> Unit,
    onOpenPermissionsIntegrations: () -> Unit,
    onOpenConversationHistory: () -> Unit,
    onOpenMemoryVault: () -> Unit = {},
    onOpenAboutBubbly: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val ownerNameState by settingsViewModel.ownerDisplayName.collectAsState()
    var ownerNameInput by rememberSaveable(ownerNameState) { mutableStateOf(ownerNameState) }
    val isWakeWordEnabled by settingsViewModel.isWakeWordEnabled.collectAsState()
    val isBareWakeKeywordEnabled by settingsViewModel.isBareWakeKeywordEnabled.collectAsState()
    val isVoiceEnrolled by settingsViewModel.isVoiceProfileEnrolled.collectAsState()
    val isDefaultAssistant by settingsViewModel.isDefaultAssistant.collectAsState()

    val isModelInstalled by settingsViewModel.isModelInstalled.collectAsState()
    val modelDownloadState by settingsViewModel.modelDownloadState.collectAsState()
    val isTtsInstalled by settingsViewModel.isTtsModelInstalled.collectAsState()
    val ttsDownloadState by settingsViewModel.ttsModelDownloadState.collectAsState()

    val isWakeWordModelInstalled by settingsViewModel.isWakeWordModelInstalled.collectAsState()
    val wakeWordDownloadState by settingsViewModel.wakeWordModelDownloadState.collectAsState()
    val wakeWordValidationMessage by settingsViewModel.wakeWordValidationMessage.collectAsState()
    val wakeWordRuntimeState by WakeWordServiceState.state.collectAsState()
    val wakeWordLastError by WakeWordServiceState.lastError.collectAsState()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (!settingsViewModel.updateWakeWordEnabled(true)) {
                Toast.makeText(
                    context,
                    "Download the wake-word model first before enabling \"Hey Bubbly\".",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            settingsViewModel.updateWakeWordEnabled(false)
            Toast.makeText(
                context,
                "Microphone permission is required for \"Hey Bubbly\" wake word.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    var sttMode by rememberSaveable { mutableStateOf(settingsViewModel.loadSttMode()) }
    var ttsMode by rememberSaveable { mutableStateOf(settingsViewModel.loadTtsMode()) }
    var edgeTtsKey by rememberSaveable { mutableStateOf(settingsViewModel.loadEdgeTtsSubscriptionKey()) }
    var showEdgeQrScanner by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        settingsViewModel.refreshModelStatus()
        settingsViewModel.refreshSecurityState()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                settingsViewModel.checkDefaultAssistantStatus()
                settingsViewModel.refreshModelStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "Assistant Settings",
                subtitle = "BUBBLY Control Hub",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Quick Navigation Hub
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "BUBBLY Modules",
                        subtitle = "Configure intelligence, security, permissions & voice",
                        icon = Icons.Default.AutoAwesome
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingsNavTile(
                        title = "Voice Enrollment",
                        subtitle = if (isVoiceEnrolled) "Owner voice profile stored" else "Set up 5–8 voice samples",
                        icon = Icons.Default.RecordVoiceOver,
                        accent = if (isVoiceEnrolled) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                        onClick = onOpenVoiceEnrollment
                    )
                    SettingsNavTile(
                        title = "Security Settings",
                        subtitle = "Speaker threshold, anti-spoof, lockout & biometric fallback",
                        icon = Icons.Default.Security,
                        accent = BubblyColors.NeonCyan,
                        onClick = onOpenSecuritySettings
                    )
                    SettingsNavTile(
                        title = "AI Provider Configuration",
                        subtitle = "${settingsViewModel.loadLlmProvider().displayName} · ${settingsViewModel.loadLlmModel().ifBlank { "No model selected" }}",
                        icon = Icons.Default.AutoAwesome,
                        accent = BubblyColors.HyperViolet,
                        onClick = onOpenAiProviderConfig
                    )
                    SettingsNavTile(
                        title = "Permissions & Integrations",
                        subtitle = if (isDefaultAssistant) "Default assistant active · Manage access" else "Runtime permissions, notifications & YouTube API",
                        icon = Icons.Default.Extension,
                        accent = BubblyColors.ElectricBlue,
                        onClick = onOpenPermissionsIntegrations
                    )
                    SettingsNavTile(
                        title = "Conversation History",
                        subtitle = "Search, resume, or delete AES-256 encrypted chats",
                        icon = Icons.Default.History,
                        accent = BubblyColors.SoftLavender,
                        onClick = onOpenConversationHistory
                    )
                    SettingsNavTile(
                        title = "Memory & Reminders",
                        subtitle = "View, edit, or delete encrypted local facts, tasks & top commands",
                        icon = Icons.Default.RecordVoiceOver,
                        accent = BubblyColors.EmeraldSuccess,
                        onClick = onOpenMemoryVault
                    )
                    SettingsNavTile(
                        title = "About BUBBLY",
                        subtitle = "Architecture, security guarantees & on-device ML stack",
                        icon = Icons.Default.Info,
                        accent = BubblyColors.TextSecondary,
                        onClick = onOpenAboutBubbly
                    )
                }

                // Owner Profile & Wake Word
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "Owner Profile & Wake Word",
                        icon = Icons.Default.Person
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = ownerNameInput,
                        onValueChange = {
                            ownerNameInput = it
                            settingsViewModel.updateOwnerDisplayName(it)
                        },
                        label = { Text("Owner Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BubblyColors.NeonCyan,
                            unfocusedBorderColor = BubblyColors.GlassBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Hearing,
                            contentDescription = null,
                            tint = BubblyColors.NeonCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Wake Word (\"Hey Bubbly\")",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = if (isWakeWordModelInstalled) {
                                    "On-device Sherpa-ONNX keyword spotting ready."
                                } else {
                                    "Install the validated KWS model below to enable \"Hey Bubbly\"."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = isWakeWordEnabled,
                            enabled = isWakeWordModelInstalled || isWakeWordEnabled,
                            onCheckedChange = { wantEnabled ->
                                if (!wantEnabled) {
                                    settingsViewModel.updateWakeWordEnabled(false)
                                } else {
                                    val hasMic = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasMic) {
                                        if (!settingsViewModel.updateWakeWordEnabled(true)) {
                                            Toast.makeText(
                                                context,
                                                "Download the wake-word model first.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BubblyColors.SpaceBlack,
                                checkedTrackColor = BubblyColors.NeonCyan
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val wwPillColor = when (wakeWordRuntimeState) {
                        WakeWordState.LISTENING -> BubblyColors.EmeraldSuccess
                        WakeWordState.STARTING, WakeWordState.TRIGGERED -> BubblyColors.NeonCyan
                        WakeWordState.PAUSED_FOR_COMMAND, WakeWordState.MUTED, WakeWordState.MODEL_MISSING -> BubblyColors.AmberWarning
                        WakeWordState.PERMISSION_DENIED, WakeWordState.ERROR -> BubblyColors.CrimsonAlert
                        WakeWordState.STOPPED -> BubblyColors.TextSecondary
                    }
                    BubblyStatusPill(
                        text = wakeWordRuntimeState.label,
                        color = wwPillColor,
                        icon = Icons.Default.Hearing
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Shows a persistent notification with Mute and Stop controls; audio is never saved. Wake word only opens command capture — it is not owner speaker authentication.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Also trigger on bare \"Bubbly\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = "Off by default to reduce false wakes during casual speech.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = isBareWakeKeywordEnabled,
                            onCheckedChange = { settingsViewModel.updateBareWakeKeywordEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BubblyColors.SpaceBlack,
                                checkedTrackColor = BubblyColors.NeonCyan
                            )
                        )
                    }

                    if (!wakeWordLastError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = wakeWordLastError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = BubblyColors.CrimsonAlert
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    ModelDownloadCard(
                        title = "Sherpa-ONNX GigaSpeech KWS INT8 (~6.0 MB)",
                        description = "Apache 2.0 on-device KeywordSpotter (SHA-256 verified) with official GitHub archive fallback for \"Hey Bubbly\" and \"Hi Bubbly\".",
                        isInstalled = isWakeWordModelInstalled,
                        downloadState = wakeWordDownloadState,
                        onDownload = { settingsViewModel.startWakeWordModelDownload() },
                        onDelete = { settingsViewModel.deleteWakeWordModel() },
                        onCancel = { settingsViewModel.cancelWakeWordModelDownload() },
                        onClear = { settingsViewModel.deleteWakeWordModel() },
                        onRetry = { settingsViewModel.startWakeWordModelDownload() },
                        installedText = "Installed & Verified (~6.0 MB)",
                        notDownloadedText = "Status: Not Downloaded",
                        deleteButtonText = "Delete",
                        downloadButtonText = "Download"
                    )

                    if (isWakeWordModelInstalled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        BubblySecondaryButton(
                            text = "Verify SHA-256",
                            icon = Icons.Default.VerifiedUser,
                            onClick = { settingsViewModel.validateWakeWordModel() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (!wakeWordValidationMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = wakeWordValidationMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isWakeWordModelInstalled) BubblyColors.EmeraldSuccess else BubblyColors.CrimsonAlert
                        )
                    }
                }

                // Speech-to-Text Settings
                BubblyGlassCard(accentColor = BubblyColors.NeonCyan) {
                    BubblySectionHeader(
                        title = "Speech-to-Text Engine",
                        subtitle = "Configure how BUBBLY transcribes your voice",
                        icon = Icons.Default.Mic
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    SelectableOptionCard(
                        selected = sttMode == SttMode.NATIVE,
                        onClick = {
                            sttMode = SttMode.NATIVE
                            settingsViewModel.updateSttMode(SttMode.NATIVE)
                        },
                        title = stringResource(id = R.string.use_native_stt),
                        description = stringResource(id = R.string.native_stt_desc)
                    )
                    SelectableOptionCard(
                        selected = sttMode == SttMode.PARAKEET,
                        enabled = isModelInstalled,
                        onClick = {
                            sttMode = SttMode.PARAKEET
                            settingsViewModel.updateSttMode(SttMode.PARAKEET)
                        },
                        title = stringResource(id = R.string.use_parakeet_stt),
                        description = if (isModelInstalled) {
                            stringResource(id = R.string.parakeet_stt_desc_enabled)
                        } else {
                            stringResource(id = R.string.parakeet_stt_desc_disabled)
                        }
                    )
                    SelectableOptionCard(
                        selected = sttMode == SttMode.HYBRID,
                        enabled = isModelInstalled,
                        onClick = {
                            sttMode = SttMode.HYBRID
                            settingsViewModel.updateSttMode(SttMode.HYBRID)
                        },
                        title = stringResource(id = R.string.use_hybrid_stt),
                        description = if (isModelInstalled) {
                            stringResource(id = R.string.hybrid_stt_desc_enabled)
                        } else {
                            stringResource(id = R.string.hybrid_stt_desc_disabled)
                        }
                    )
                    SelectableOptionCard(
                        selected = sttMode == SttMode.API,
                        onClick = {
                            sttMode = SttMode.API
                            settingsViewModel.updateSttMode(SttMode.API)
                        },
                        title = stringResource(id = R.string.use_api_stt),
                        description = stringResource(id = R.string.api_stt_desc)
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    ModelDownloadCard(
                        title = stringResource(id = R.string.parakeet_model_title),
                        description = stringResource(id = R.string.parakeet_model_desc),
                        isInstalled = isModelInstalled,
                        downloadState = modelDownloadState,
                        onDownload = { settingsViewModel.startModelDownload() },
                        onDelete = { settingsViewModel.deleteModel() },
                        onCancel = { settingsViewModel.cancelModelDownload() },
                        onClear = { settingsViewModel.deleteModel() },
                        onRetry = { settingsViewModel.startModelDownload() },
                        installedText = stringResource(id = R.string.status_installed),
                        notDownloadedText = stringResource(id = R.string.status_not_downloaded),
                        deleteButtonText = stringResource(id = R.string.delete_model),
                        downloadButtonText = stringResource(id = R.string.download_model)
                    )
                }

                // Text-to-Speech Settings
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Text-to-Speech Engine",
                        subtitle = "Configure BUBBLY's voice output",
                        icon = Icons.Default.Speaker
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    SelectableOptionCard(
                        selected = ttsMode == TtsMode.NATIVE,
                        onClick = {
                            ttsMode = TtsMode.NATIVE
                            settingsViewModel.updateTtsMode(TtsMode.NATIVE)
                        },
                        title = "Native Android TTS",
                        description = "Fast built-in device speech synthesis."
                    )
                    SelectableOptionCard(
                        selected = ttsMode == TtsMode.OFFLINE,
                        enabled = isTtsInstalled,
                        onClick = {
                            ttsMode = TtsMode.OFFLINE
                            settingsViewModel.updateTtsMode(TtsMode.OFFLINE)
                        },
                        title = "Offline Supertonic TTS (ONNX)",
                        description = if (isTtsInstalled) "On-device neural synthesis ready." else "Download Supertonic model below first."
                    )
                    SelectableOptionCard(
                        selected = ttsMode == TtsMode.API,
                        onClick = {
                            ttsMode = TtsMode.API
                            settingsViewModel.updateTtsMode(TtsMode.API)
                        },
                        title = stringResource(id = R.string.use_api_tts),
                        description = stringResource(id = R.string.api_tts_desc)
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = edgeTtsKey,
                        onValueChange = {
                            edgeTtsKey = it
                            settingsViewModel.updateEdgeTtsSubscriptionKey(it)
                        },
                        label = { Text(stringResource(id = R.string.edge_tts_subscription_key)) },
                        visualTransformation = PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEdgeQrScanner = true }) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = "Scan Edge TTS Key",
                                    tint = BubblyColors.NeonCyan
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    ModelDownloadCard(
                        title = "Supertonic English Offline TTS (int8)",
                        description = "On-device Sherpa-ONNX neural TTS (~66 MB).",
                        isInstalled = isTtsInstalled,
                        downloadState = ttsDownloadState,
                        onDownload = { settingsViewModel.startTtsModelDownload() },
                        onDelete = { settingsViewModel.deleteTtsModel() },
                        onCancel = { settingsViewModel.cancelTtsModelDownload() },
                        onClear = { settingsViewModel.deleteTtsModel() },
                        onRetry = { settingsViewModel.startTtsModelDownload() },
                        installedText = "Installed (~66 MB)",
                        notDownloadedText = "Status: Not Downloaded",
                        deleteButtonText = "Delete",
                        downloadButtonText = "Download"
                    )

                    BubblySecondaryButton(
                        text = "Open System TTS Settings",
                        onClick = {
                            try {
                                context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: Exception) {
                                Toast.makeText(context, "System TTS settings unavailable", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showEdgeQrScanner) {
        QrScannerDialog(
            onDismissRequest = { showEdgeQrScanner = false },
            onCodeScanned = { raw ->
                showEdgeQrScanner = false
                val trimmed = raw.trim()
                val extracted = try {
                    if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        val obj = JSONObject(trimmed)
                        listOf("edge_tts_key", "edgeTtsKey", "edge_tts_subscription_key", "tts_key")
                            .firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }
                    } else {
                        trimmed.takeIf { it.isNotBlank() }
                    }
                } catch (_: Exception) {
                    null
                }
                if (!extracted.isNullOrBlank()) {
                    edgeTtsKey = extracted
                    settingsViewModel.updateEdgeTtsSubscriptionKey(extracted)
                    Toast.makeText(context, "Imported Edge TTS Key", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun SettingsNavTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    BubblyGlassCard(
        onClick = onClick,
        accentColor = accent.copy(alpha = 0.5f),
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BubblyColors.TextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = BubblyColors.TextSecondary
                )
            }
            BubblyStatusPill(text = "Open", color = accent)
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = BubblyColors.TextSecondary
            )
        }
    }
}
