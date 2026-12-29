package com.app.assistant.presentation.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.domain.VoiceAuthDecision
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.components.findFragmentActivity
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.security.AndroidBiometricAuthManager
import com.app.assistant.security.BiometricAvailability
import com.app.assistant.security.BiometricOutcome
import com.app.assistant.security.SecurityRuntime
import com.app.assistant.security.SpeakerModelManager
import com.app.assistant.ui.screen.ModelDownloadCard
import com.app.assistant.viewmodel.DownloadState
import com.app.assistant.viewmodel.VoiceEnrollmentViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live owner voice enrollment and verification self-test screen powered by Sherpa-ONNX
 * 3D-Speaker CAM++ embeddings, acoustic quality/anti-replay checks, and Android Keystore
 * AES-256-GCM local template storage.
 *
 * Raw recordings are never saved to disk; only the encrypted centroid embedding is retained.
 */
@Composable
fun VoiceEnrollmentScreen(
    ownerDisplayName: String,
    voiceEnrollmentViewModel: VoiceEnrollmentViewModel,
    onProfileStateChanged: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uiState by voiceEnrollmentViewModel.uiState.collectAsState()
    val isTestingVoice by voiceEnrollmentViewModel.isTestingVoice.collectAsState()
    val lastDecision by voiceEnrollmentViewModel.lastVerificationDecision.collectAsState()
    val lockoutRemaining by voiceEnrollmentViewModel.lockoutRemainingSeconds.collectAsState()
    val modelValidationMsg by voiceEnrollmentViewModel.modelValidationMessage.collectAsState()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
    }

    var showDeleteDialog by remember { mutableStateOf(false) }
    val securityRuntime = remember(context) { SecurityRuntime.getInstance(context) }
    val currentPolicy = remember(context) { securityRuntime.settingsRepository.getSecurityPolicy() }
    val biometricsAvailability = remember(context, currentPolicy) {
        securityRuntime.biometricAuthManager.canAuthenticate(
            requireStrongOnly = currentPolicy.requireStrongBiometricOnly,
            allowDeviceCredential = currentPolicy.allowDeviceCredentialFallback
        )
    }
    val biometricsAvailable = biometricsAvailability == BiometricAvailability.AVAILABLE ||
        biometricsAvailability == BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE
    var biometricGuardMessage by remember { mutableStateOf<String?>(null) }

    fun runWithBiometricGuardIfEnrolled(title: String, description: String, onApproved: () -> Unit) {
        val activity = context.findFragmentActivity()
        if (uiState.isEnrolled && biometricsAvailable && activity != null) {
            securityRuntime.biometricAuthManager.authenticate(
                activity = activity,
                title = title,
                subtitle = "BUBBLY Owner Profile Guard",
                description = "$description\n${AndroidBiometricAuthManager.HONEST_DISCLOSURE}",
                requireStrongOnly = currentPolicy.requireStrongBiometricOnly,
                allowDeviceCredential = currentPolicy.allowDeviceCredentialFallback,
                onOutcome = { outcome ->
                    when (outcome) {
                        is BiometricOutcome.Success -> {
                            biometricGuardMessage = null
                            onApproved()
                        }
                        is BiometricOutcome.Cancelled -> {
                            biometricGuardMessage = "Biometric verification cancelled; existing voice profile unchanged."
                        }
                        is BiometricOutcome.Failed -> {
                            biometricGuardMessage = "Biometric verification failed: ${outcome.message}"
                        }
                        is BiometricOutcome.Unavailable -> {
                            biometricGuardMessage = "Biometric unavailable: ${outcome.reason}"
                        }
                    }
                }
            )
        } else if (uiState.isEnrolled && !biometricsAvailable) {
            // Fail closed when profile is enrolled and no device biometric/screen lock is available.
            biometricGuardMessage =
                "Profile change blocked: set a device biometric or screen lock (PIN/pattern/password) in Android Settings before overwriting or deleting an enrolled owner voice profile."
        } else {
            biometricGuardMessage = null
            onApproved()
        }
    }

    LaunchedEffect(Unit) {
        voiceEnrollmentViewModel.refreshStatus()
    }

    LaunchedEffect(uiState.isEnrolled, uiState.enrolledAtTimestamp, lockoutRemaining) {
        onProfileStateChanged()
    }

    val modelDownloadState = remember(
        uiState.isModelDownloading,
        uiState.modelDownloadProgress,
        uiState.modelDownloadError,
        uiState.isSpeakerModelInstalled
    ) {
        when {
            uiState.isModelDownloading -> DownloadState.Downloading(
                progress = uiState.modelDownloadProgress,
                currentBytes = (uiState.modelDownloadProgress * SpeakerModelManager.EXPECTED_SIZE_BYTES).toLong(),
                totalBytes = SpeakerModelManager.EXPECTED_SIZE_BYTES
            )
            uiState.modelDownloadError != null -> DownloadState.Error(uiState.modelDownloadError.orEmpty())
            uiState.isSpeakerModelInstalled -> DownloadState.Completed
            else -> DownloadState.Idle
        }
    }

    val orbStatus = when {
        lockoutRemaining > 0L -> AssistantStatus.LOCKED_OUT
        uiState.isRecordingSample || isTestingVoice -> AssistantStatus.LISTENING
        uiState.isEnrolled -> AssistantStatus.IDLE
        else -> AssistantStatus.AUTHENTICATING
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "Voice Enrollment",
                subtitle = "Owner Speaker Profile · $ownerDisplayName",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BubblyOrb(
                    status = orbStatus,
                    audioAmplitude = uiState.liveAmplitude,
                    size = 132.dp
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (badgeText, badgeColor, badgeIcon) = when {
                        lockoutRemaining > 0L -> Triple("Cooldown: ${lockoutRemaining}s", BubblyColors.CrimsonAlert, Icons.Default.Lock)
                        !uiState.isSpeakerModelInstalled -> Triple("Speaker Model Missing", BubblyColors.AmberWarning, Icons.Default.Info)
                        uiState.isEnrolled -> Triple("Owner Profile Encrypted", BubblyColors.EmeraldSuccess, Icons.Default.CheckCircle)
                        else -> Triple("Ready to Enroll (${uiState.capturedCount}/${uiState.targetSampleCount})", BubblyColors.NeonCyan, Icons.Default.RecordVoiceOver)
                    }
                    BubblyStatusPill(text = badgeText, color = badgeColor, icon = badgeIcon)
                }

                // Feedback banners
                uiState.lastStatusMessage?.let { msg ->
                    BubblyGlassCard(accentColor = BubblyColors.EmeraldSuccess) {
                        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = BubblyColors.EmeraldSuccess)
                    }
                }
                uiState.lastErrorMessage?.let { err ->
                    BubblyGlassCard(accentColor = BubblyColors.CrimsonAlert) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = BubblyColors.CrimsonAlert, modifier = Modifier.size(18.dp))
                            Text(text = err, style = MaterialTheme.typography.bodySmall, color = BubblyColors.CrimsonAlert)
                        }
                    }
                }
                biometricGuardMessage?.let { guardMsg ->
                    BubblyGlassCard(accentColor = BubblyColors.AmberWarning) {
                        Text(text = guardMsg, style = MaterialTheme.typography.bodySmall, color = BubblyColors.AmberWarning)
                    }
                }

                // Security & honesty disclosure card
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "On-Device Speaker Verification",
                        subtitle = "Keystore AES-256-GCM · Zero raw audio saved",
                        icon = Icons.Default.Shield
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "BUBBLY extracts a mathematical speaker embedding locally using 3D-Speaker CAM++ and encrypts only the averaged template with Android Keystore AES-256-GCM (fail-closed if missing). Anti-replay blocks exact and near-duplicate recordings alongside acoustic liveness heuristics — note this is not a certified neural deepfake/ASVspoof detector.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )
                    if (uiState.isEnrolled && uiState.enrolledAtTimestamp != null) {
                        val formatted = remember(uiState.enrolledAtTimestamp) {
                            SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(uiState.enrolledAtTimestamp!!))
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Enrolled template saved: $formatted",
                            style = MaterialTheme.typography.labelSmall,
                            color = BubblyColors.EmeraldSuccess
                        )
                    }
                }

                // Speaker model download & SHA-256 integrity card
                BubblyGlassCard(accentColor = if (uiState.isSpeakerModelInstalled) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning) {
                    BubblySectionHeader(
                        title = "Speaker Verification Model",
                        subtitle = "Official k2-fsa/sherpa-onnx release (~28.2 MB, SHA-256 verified)",
                        icon = Icons.Default.VerifiedUser
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ModelDownloadCard(
                        title = SpeakerModelManager.MODEL_DISPLAY_NAME,
                        description = "ONNX 16 kHz VoxCeleb speaker embedding extractor used exclusively on-device.",
                        isInstalled = uiState.isSpeakerModelInstalled,
                        downloadState = modelDownloadState,
                        onDownload = { voiceEnrollmentViewModel.startSpeakerModelDownload() },
                        onDelete = { voiceEnrollmentViewModel.deleteSpeakerModel() },
                        onCancel = { voiceEnrollmentViewModel.cancelSpeakerModelDownload() },
                        onClear = { voiceEnrollmentViewModel.deleteSpeakerModel() },
                        onRetry = { voiceEnrollmentViewModel.startSpeakerModelDownload() },
                        installedText = "Installed & Verified (~28.2 MB)",
                        notDownloadedText = "Status: Not Downloaded (Fail-Closed)",
                        deleteButtonText = "Delete",
                        downloadButtonText = "Download"
                    )
                    if (uiState.isSpeakerModelInstalled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        BubblySecondaryButton(
                            text = "Verify SHA-256",
                            icon = Icons.Default.VerifiedUser,
                            onClick = { voiceEnrollmentViewModel.verifySpeakerModelIntegrity() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (!modelValidationMsg.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = modelValidationMsg.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (uiState.isSpeakerModelInstalled) BubblyColors.EmeraldSuccess else BubblyColors.CrimsonAlert
                        )
                    }
                }

                // Microphone permission card
                BubblyGlassCard(
                    accentColor = if (hasMicPermission) BubblyColors.EmeraldSuccess else BubblyColors.ElectricBlue
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Microphone Access",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = if (hasMicPermission) {
                                    "RECORD_AUDIO granted for transient 16 kHz local capture."
                                } else {
                                    "Required to record enrollment samples locally."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        if (hasMicPermission) {
                            BubblyStatusPill(
                                text = "Granted",
                                color = BubblyColors.EmeraldSuccess,
                                icon = Icons.Default.CheckCircle
                            )
                        } else {
                            BubblyPrimaryButton(
                                text = "Grant Mic",
                                icon = Icons.Default.Mic,
                                onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                            )
                        }
                    }
                }

                // Guided 5-8 sample capture card
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "Guided Voice Samples (${uiState.capturedCount}/${uiState.targetSampleCount})",
                        subtitle = "Speak naturally for 1.5–4.5s per phrase; raw audio is discarded immediately",
                        icon = Icons.Default.RecordVoiceOver
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(5, 6, 7, 8).forEach { count ->
                            FilterChip(
                                selected = uiState.targetSampleCount == count,
                                enabled = !uiState.isRecordingSample && !isTestingVoice,
                                onClick = { voiceEnrollmentViewModel.setTargetSampleCount(count) },
                                label = { Text("$count") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BubblyColors.ElectricBlue.copy(alpha = 0.25f),
                                    selectedLabelColor = BubblyColors.NeonCyan
                                )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (uiState.targetSampleCount > 0) {
                                (uiState.capturedCount.toFloat() / uiState.targetSampleCount.toFloat()).coerceIn(0f, 1f)
                            } else 0f
                        },
                        modifier = Modifier.fillMaxWidth(),
                        color = BubblyColors.NeonCyan,
                        trackColor = BubblyColors.MidnightNavy
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    uiState.samples.forEach { sample ->
                        val isRecordingThis = uiState.isRecordingSample && uiState.activeSampleIndex == sample.index
                        val borderColor = when {
                            isRecordingThis -> BubblyColors.NeonCyan
                            sample.isCaptured -> BubblyColors.EmeraldSuccess.copy(alpha = 0.7f)
                            else -> BubblyColors.GlassBorder.copy(alpha = 0.55f)
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = BubblyColors.MidnightNavy,
                            border = BorderStroke(1.dp, borderColor)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .background(
                                            if (sample.isCaptured) BubblyColors.EmeraldSuccess.copy(alpha = 0.2f)
                                            else BubblyColors.ElectricBlue.copy(alpha = 0.2f),
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (sample.isCaptured) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Captured",
                                            tint = BubblyColors.EmeraldSuccess,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "${sample.index + 1}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = BubblyColors.NeonCyan
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "\"${sample.promptPhrase}\"",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BubblyColors.TextPrimary
                                    )
                                    Text(
                                        text = if (isRecordingThis) "Recording... tap Stop when finished" else sample.qualityFeedback,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when {
                                            isRecordingThis -> BubblyColors.NeonCyan
                                            sample.isCaptured -> BubblyColors.EmeraldSuccess
                                            else -> BubblyColors.TextMuted
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (isRecordingThis) {
                                    BubblySecondaryButton(
                                        text = "Stop",
                                        icon = Icons.Default.Stop,
                                        accentColor = BubblyColors.CrimsonAlert,
                                        onClick = { voiceEnrollmentViewModel.stopRecordingSampleAndEvaluate() }
                                    )
                                } else {
                                    BubblySecondaryButton(
                                        text = if (sample.isCaptured) "Redo" else "Rec",
                                        icon = Icons.Default.Mic,
                                        enabled = hasMicPermission && uiState.isSpeakerModelInstalled && !uiState.isRecordingSample && !isTestingVoice,
                                        onClick = { voiceEnrollmentViewModel.startRecordingSample(sample.index) }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    BubblyPrimaryButton(
                        text = if (uiState.isEnrolled) "Verify & Overwrite Profile" else "Complete & Encrypt Profile",
                        icon = Icons.Default.Lock,
                        enabled = uiState.canCompleteEnrollment && !uiState.isRecordingSample && !isTestingVoice,
                        onClick = {
                            runWithBiometricGuardIfEnrolled(
                                title = "Confirm Voice Profile Update",
                                description = "Verify before replacing the existing encrypted owner voice profile."
                            ) {
                                voiceEnrollmentViewModel.completeEnrollment()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Live speaker verification self-test card
                if (uiState.isEnrolled && uiState.isSpeakerModelInstalled) {
                    BubblyGlassCard(accentColor = BubblyColors.NeonCyan) {
                        BubblySectionHeader(
                            title = "Test Owner Voice Verification",
                            subtitle = "Speak live or let someone else test rejection",
                            icon = Icons.Default.GraphicEq
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (isTestingVoice) {
                            BubblySecondaryButton(
                                text = "Stop & Verify",
                                icon = Icons.Default.Stop,
                                accentColor = BubblyColors.CrimsonAlert,
                                onClick = { voiceEnrollmentViewModel.stopVerificationTestAndEvaluate() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            BubblyPrimaryButton(
                                text = if (lockoutRemaining > 0L) "Locked Out (${lockoutRemaining}s)" else "Test My Voice",
                                icon = Icons.Default.Mic,
                                enabled = hasMicPermission && !uiState.isRecordingSample && lockoutRemaining <= 0L,
                                onClick = { voiceEnrollmentViewModel.startVerificationTest() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        lastDecision?.let { decision ->
                            Spacer(modifier = Modifier.height(10.dp))
                            VerificationDecisionBanner(decision)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BubblySecondaryButton(
                        text = "Security Policy",
                        icon = Icons.Default.Shield,
                        onClick = onOpenSecuritySettings,
                        modifier = Modifier.weight(1f)
                    )
                    if (uiState.isEnrolled) {
                        BubblySecondaryButton(
                            text = "Delete Profile",
                            icon = Icons.Default.Delete,
                            accentColor = BubblyColors.CrimsonAlert,
                            onClick = { showDeleteDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Voice Profile") },
            text = {
                Text(
                    if (biometricsAvailable) {
                        "Wipe the AES-256-GCM encrypted owner speaker template from this device? You will be prompted to verify an enrolled device biometric first."
                    } else {
                        "No device biometric is enrolled on this phone. Confirm carefully to wipe the AES-256-GCM encrypted owner speaker template. Sensitive actions will fail closed until re-enrolled."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        runWithBiometricGuardIfEnrolled(
                            title = "Confirm Voice Profile Wipe",
                            description = "Verify to overwrite and wipe the encrypted owner voice profile."
                        ) {
                            voiceEnrollmentViewModel.deleteVoiceProfile()
                        }
                    }
                ) {
                    Text(if (biometricsAvailable) "Verify & Delete" else "Delete", color = BubblyColors.CrimsonAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun VerificationDecisionBanner(decision: VoiceAuthDecision) {
    val (title, detail, color) = when (decision) {
        is VoiceAuthDecision.VerifiedOwner -> Triple(
            "Verified Owner",
            "Similarity ${(decision.similarityScore * 100).toInt()}% (threshold ${(decision.thresholdUsed * 100).toInt()}%) · SNR ${decision.qualityReport.estimatedSnrDb.toInt()} dB · Liveness ${(decision.spoofReport.livenessScore * 100).toInt()}%",
            BubblyColors.EmeraldSuccess
        )
        is VoiceAuthDecision.RejectedSpeaker -> Triple(
            "Unauthorized Speaker Rejected",
            "Similarity ${(decision.similarityScore * 100).toInt()}% < ${(decision.thresholdUsed * 100).toInt()}% · Attempts left before cooldown: ${decision.remainingAttemptsBeforeLockout}",
            BubblyColors.CrimsonAlert
        )
        is VoiceAuthDecision.RejectedLowQuality -> Triple(
            "Low Audio Quality",
            decision.qualityReport.rejectionReason ?: "Please speak clearly in a quieter place.",
            BubblyColors.AmberWarning
        )
        is VoiceAuthDecision.RejectedSpoofOrReplay -> Triple(
            if (decision.spoofReport.isDuplicateReplay) "Replay Blocked" else "Anti-Spoof Check Failed",
            decision.spoofReport.reason ?: "Speak live into the microphone.",
            BubblyColors.CrimsonAlert
        )
        is VoiceAuthDecision.LockedOut -> Triple(
            "Security Cooldown Active",
            "${decision.cooldownRemainingSeconds}s remaining after ${decision.failedAttempts} failed attempts.",
            BubblyColors.CrimsonAlert
        )
        is VoiceAuthDecision.NotConfigured -> Triple(
            "Voice Auth Not Configured",
            decision.reason,
            BubblyColors.AmberWarning
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = color)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = detail, style = MaterialTheme.typography.bodySmall, color = BubblyColors.TextPrimary)
        }
    }
}
