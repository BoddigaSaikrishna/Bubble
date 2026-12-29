package com.app.assistant.presentation.components

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.domain.BiometricPromptState
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.VoiceAuthDecision
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.security.ActionAuthorizationEngine
import com.app.assistant.security.AndroidBiometricAuthManager

/**
 * In-flight owner verification challenge shown before BUBBLY executes a sensitive command
 * or reads sensitive device data (such as contacts).
 */
data class PendingAuthChallenge(
    val request: PendingActionRequest,
    val reason: String,
    val canRunVoiceAuth: Boolean,
    val allowBiometricFallback: Boolean,
    val isLockedOut: Boolean = false,
    val lockoutRemainingSeconds: Long = 0L,
    val lastVoiceDecision: VoiceAuthDecision? = null,
    val isCapturingVoice: Boolean = false,
    val voiceCaptureAmplitude: Float = 0f,
    val challengePhrase: String? = null
)

/**
 * Safely unwraps Compose [LocalContext] to a [FragmentActivity] for Android BiometricPrompt.
 */
fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return null
}

/**
 * Modal security gate requiring Owner Voice Verification or Android BiometricPrompt
 * before any sensitive command proceeds.
 */
@Composable
fun SecurityAuthorizationDialog(
    challenge: PendingAuthChallenge,
    biometricState: BiometricPromptState,
    onStartVoiceVerification: () -> Unit,
    onStopVoiceVerification: () -> Unit,
    onRefreshChallengePhrase: () -> Unit = {},
    onUseBiometric: () -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onCancel: () -> Unit
) {
    val accentColor = when {
        challenge.isLockedOut -> BubblyColors.CrimsonAlert
        challenge.lastVoiceDecision is VoiceAuthDecision.RejectedSpeaker ||
            challenge.lastVoiceDecision is VoiceAuthDecision.RejectedSpoofOrReplay ||
            biometricState is BiometricPromptState.Failed -> BubblyColors.CrimsonAlert
        challenge.isCapturingVoice -> BubblyColors.NeonCyan
        !challenge.canRunVoiceAuth -> BubblyColors.AmberWarning
        else -> BubblyColors.ElectricBlue
    }

    val orbStatus = when {
        challenge.isLockedOut -> AssistantStatus.LOCKED_OUT
        challenge.isCapturingVoice -> AssistantStatus.LISTENING
        biometricState is BiometricPromptState.Prompting -> AssistantStatus.BIOMETRIC_REQUIRED
        else -> AssistantStatus.AUTHENTICATING
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = BubblyColors.MidnightNavy,
            border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BubblyOrb(
                    status = orbStatus,
                    audioAmplitude = challenge.voiceCaptureAmplitude,
                    size = 86.dp
                )

                Text(
                    text = "Authorization Required",
                    style = MaterialTheme.typography.titleMedium,
                    color = BubblyColors.TextPrimary
                )

                BubblyStatusPill(
                    text = challenge.request.title,
                    color = accentColor,
                    icon = if (challenge.isLockedOut) Icons.Default.Lock else Icons.Default.Shield
                )

                Text(
                    text = challenge.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = BubblyColors.TextSecondary
                )

                challenge.lastVoiceDecision?.let { decision ->
                    AuthDecisionNotice(decision)
                }

                when (biometricState) {
                    is BiometricPromptState.Failed -> {
                        InlineNoticeBanner(
                            title = if (biometricState.isLockout) "Biometric Lockout" else "Biometric Failed",
                            detail = biometricState.message,
                            color = BubblyColors.CrimsonAlert
                        )
                    }
                    is BiometricPromptState.Cancelled -> {
                        InlineNoticeBanner(
                            title = "Biometric Cancelled",
                            detail = "Authentication is still required. Pending action was not executed.",
                            color = BubblyColors.AmberWarning
                        )
                    }
                    is BiometricPromptState.Unavailable -> {
                        InlineNoticeBanner(
                            title = "Biometric Unavailable",
                            detail = biometricState.reason,
                            color = BubblyColors.AmberWarning
                        )
                    }
                    else -> Unit
                }

                if (challenge.canRunVoiceAuth && !challenge.isLockedOut) {
                    challenge.challengePhrase?.let { phrase ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BubblyColors.DeepCard,
                            border = BorderStroke(1.dp, BubblyColors.GlassBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Suggested read-aloud prompt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = BubblyColors.NeonCyan
                                    )
                                    if (!challenge.isCapturingVoice) {
                                        androidx.compose.material3.TextButton(onClick = onRefreshChallengePhrase) {
                                            Text("New prompt", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                Text(
                                    text = "\"$phrase\"",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BubblyColors.TextPrimary
                                )
                                Text(
                                    text = "Varies each attempt against static recordings. Identity is verified by your CAM++ voice profile or device biometric — phrase text is not matched by ASR and does not prove identity.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BubblyColors.TextMuted
                                )
                            }
                        }
                    }
                    if (challenge.isCapturingVoice) {
                        BubblySecondaryButton(
                            text = "Stop & Verify Voice",
                            icon = Icons.Default.Stop,
                            accentColor = BubblyColors.CrimsonAlert,
                            onClick = onStopVoiceVerification,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        BubblyPrimaryButton(
                            text = if (challenge.lastVoiceDecision != null) "Retry Owner Voice" else "Verify Owner Voice",
                            icon = Icons.Default.Mic,
                            onClick = onStartVoiceVerification,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else if (!challenge.isLockedOut) {
                    BubblySecondaryButton(
                        text = "Enroll Owner Voice",
                        icon = Icons.Default.Mic,
                        accentColor = BubblyColors.NeonCyan,
                        onClick = {
                            onCancel()
                            onOpenVoiceEnrollment()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (challenge.allowBiometricFallback && !challenge.isCapturingVoice) {
                    BubblySecondaryButton(
                        text = "Use Device Biometric",
                        icon = Icons.Default.Fingerprint,
                        accentColor = BubblyColors.EmeraldSuccess,
                        onClick = onUseBiometric,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = AndroidBiometricAuthManager.HONEST_DISCLOSURE,
                        style = MaterialTheme.typography.labelSmall,
                        color = BubblyColors.TextMuted
                    )
                }

                BubblySecondaryButton(
                    text = "Cancel Action",
                    icon = Icons.Default.ErrorOutline,
                    accentColor = BubblyColors.CrimsonAlert,
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Explicit user confirmation modal shown AFTER authorization for consequential actions
 * (such as outgoing phone calls, SMS sending, or confirmed app launches).
 */
@Composable
fun ActionConfirmationDialog(
    request: PendingActionRequest,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = BubblyColors.MidnightNavy,
            border = BorderStroke(1.2.dp, BubblyColors.NeonCyan.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = BubblyColors.NeonCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Confirm ${request.title}",
                        style = MaterialTheme.typography.titleMedium,
                        color = BubblyColors.TextPrimary
                    )
                }

                BubblyStatusPill(
                    text = "Authorized via ${ActionAuthorizationEngine.displaySource(request.authorizationSource)}",
                    color = BubblyColors.EmeraldSuccess,
                    icon = Icons.Default.CheckCircle
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = BubblyColors.DeepCard,
                    border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = request.targetLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = BubblyColors.TextPrimary
                        )
                        if (!request.secondaryPayload.isNullOrBlank()) {
                            Text(
                                text = request.secondaryPayload,
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.NeonCyan
                            )
                        }
                        Text(
                            text = request.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = BubblyColors.TextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BubblySecondaryButton(
                        text = "Cancel",
                        accentColor = BubblyColors.CrimsonAlert,
                        onClick = onCancel,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    BubblyPrimaryButton(
                        text = "Confirm",
                        icon = Icons.Default.CheckCircle,
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthDecisionNotice(decision: VoiceAuthDecision) {
    val (title, detail, color) = when (decision) {
        is VoiceAuthDecision.VerifiedOwner -> Triple(
            "Owner Verified",
            "Similarity ${(decision.similarityScore * 100).toInt()}% (threshold ${(decision.thresholdUsed * 100).toInt()}%).",
            BubblyColors.EmeraldSuccess
        )
        is VoiceAuthDecision.RejectedSpeaker -> Triple(
            "Unauthorized Speaker Rejected",
            "Similarity ${(decision.similarityScore * 100).toInt()}% < ${(decision.thresholdUsed * 100).toInt()}%. Attempts left before cooldown: ${decision.remainingAttemptsBeforeLockout}.",
            BubblyColors.CrimsonAlert
        )
        is VoiceAuthDecision.RejectedLowQuality -> Triple(
            "Low Audio Quality",
            decision.qualityReport.rejectionReason ?: "Speak clearly closer to the mic.",
            BubblyColors.AmberWarning
        )
        is VoiceAuthDecision.RejectedSpoofOrReplay -> Triple(
            if (decision.spoofReport.isDuplicateReplay) "Replay Blocked" else "Anti-Spoof Check Failed",
            decision.spoofReport.reason ?: "Speak a fresh phrase live.",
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
    InlineNoticeBanner(title = title, detail = detail, color = color)
}

@Composable
private fun InlineNoticeBanner(
    title: String,
    detail: String,
    color: androidx.compose.ui.graphics.Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = color)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = detail, style = MaterialTheme.typography.bodySmall, color = BubblyColors.TextPrimary)
        }
    }
}
