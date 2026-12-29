package com.app.assistant.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.SecurityAuditEntry
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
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
import com.app.assistant.security.SecurityPolicyGuard
import com.app.assistant.security.SecurityRuntime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Configures BUBBLY owner voice authentication thresholds, anti-spoofing, lockout rules,
 * BiometricPrompt fallback, explicit confirmation policies, and redacted audit visibility.
 */
@Composable
fun SecuritySettingsScreen(
    policy: SecurityPolicyConfig,
    isVoiceProfileEnrolled: Boolean,
    lockoutRemainingSeconds: Long,
    auditEntries: List<SecurityAuditEntry> = emptyList(),
    sharePreferencesWithAi: Boolean = false,
    neuralPadBackendAvailable: Boolean = false,
    onUpdatePolicy: (SecurityPolicyConfig) -> Unit,
    onUpdateSharePreferencesWithAi: (Boolean) -> Unit = {},
    onOpenVoiceEnrollment: () -> Unit,
    onClearVoiceProfile: () -> Unit,
    onClearAuditLog: () -> Unit = {},
    onWipeAllLocalData: (includeModels: Boolean, onDone: (Boolean) -> Unit) -> Unit = { _, done -> done(false) },
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val securityRuntime = remember(context) { SecurityRuntime.getInstance(context) }
    val availability = remember(context, policy.requireStrongBiometricOnly, policy.allowDeviceCredentialFallback) {
        securityRuntime.biometricAuthManager.canAuthenticate(
            requireStrongOnly = policy.requireStrongBiometricOnly,
            allowDeviceCredential = policy.allowDeviceCredentialFallback
        )
    }
    val hasDeviceAuth = availability == BiometricAvailability.AVAILABLE ||
        availability == BiometricAvailability.CREDENTIAL_ONLY_AVAILABLE
    val biometricCapability = remember(availability, hasDeviceAuth) {
        AndroidBiometricAuthManager.availabilityMessage(availability) to hasDeviceAuth
    }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var showFullWipeConfirm by remember { mutableStateOf(false) }
    var wipeIncludeModels by remember { mutableStateOf(false) }
    var isWipingAll by remember { mutableStateOf(false) }
    var pendingNoLockWeakeningPolicy by remember { mutableStateOf<SecurityPolicyConfig?>(null) }
    var wipeFeedback by remember { mutableStateOf<String?>(null) }
    var draftSimilarity by remember(policy.similarityThreshold) { mutableStateOf(policy.similarityThreshold) }
    var draftAntiSpoof by remember(policy.antiSpoofSensitivity) { mutableStateOf(policy.antiSpoofSensitivity) }

    fun revertDrafts() {
        draftSimilarity = policy.similarityThreshold
        draftAntiSpoof = policy.antiSpoofSensitivity
    }

    fun applyPolicyChange(updated: SecurityPolicyConfig) {
        val activity = context.findFragmentActivity()
        val weakens = SecurityPolicyGuard.isWeakeningChange(policy, updated)
        if (!weakens) {
            wipeFeedback = null
            onUpdatePolicy(updated)
            return
        }
        if (biometricCapability.second && activity != null) {
            securityRuntime.biometricAuthManager.authenticate(
                activity = activity,
                title = "Authorize Security Policy Change",
                subtitle = "BUBBLY Protection Guard",
                description = "Verify before weakening voice authentication, anti-spoof, lockout, or confirmation settings.\n${AndroidBiometricAuthManager.HONEST_DISCLOSURE}",
                requireStrongOnly = policy.requireStrongBiometricOnly,
                allowDeviceCredential = policy.allowDeviceCredentialFallback,
                onOutcome = { outcome ->
                    when (outcome) {
                        is BiometricOutcome.Success -> {
                            wipeFeedback = null
                            onUpdatePolicy(updated)
                        }
                        is BiometricOutcome.Cancelled -> {
                            revertDrafts()
                            wipeFeedback = "Policy change cancelled; previous protection kept."
                        }
                        is BiometricOutcome.Failed -> {
                            revertDrafts()
                            wipeFeedback = "Device authentication failed; policy unchanged (${outcome.message})."
                        }
                        is BiometricOutcome.Unavailable -> {
                            revertDrafts()
                            wipeFeedback = "Device authentication unavailable; policy unchanged (${outcome.reason})."
                        }
                    }
                }
            )
        } else if (isVoiceProfileEnrolled) {
            // Fail closed: never allow silently weakening policy while an owner voice profile is active.
            revertDrafts()
            wipeFeedback = "Policy weakening blocked: no device biometric or screen lock (PIN/pattern/password) is enrolled. Configure a screen lock in Android Settings to authorize weakening protection."
        } else {
            pendingNoLockWeakeningPolicy = updated
        }
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "Security Settings",
                subtitle = "Owner Voice Auth & Biometric Policy",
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
                // Status Overview Card
                BubblyGlassCard(
                    accentColor = if (lockoutRemainingSeconds > 0L) BubblyColors.CrimsonAlert else BubblyColors.ElectricBlue
                ) {
                    BubblySectionHeader(
                        title = "Protection Posture",
                        subtitle = "Stored securely via Android Keystore EncryptedSharedPreferences",
                        icon = Icons.Default.Shield
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        BubblyStatusPill(
                            text = if (isVoiceProfileEnrolled) "Voice Enrolled" else "Voice Not Enrolled",
                            color = if (isVoiceProfileEnrolled) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                            icon = Icons.Default.RecordVoiceOver
                        )
                        if (lockoutRemainingSeconds > 0L) {
                            BubblyStatusPill(
                                text = "Lockout: ${lockoutRemainingSeconds}s",
                                color = BubblyColors.CrimsonAlert,
                                icon = Icons.Default.Lock
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BubblyPrimaryButton(
                            text = if (isVoiceProfileEnrolled) "Manage Voice Profile" else "Open Voice Enrollment",
                            icon = Icons.Default.RecordVoiceOver,
                            onClick = onOpenVoiceEnrollment,
                            modifier = Modifier.weight(1f)
                        )
                        if (isVoiceProfileEnrolled) {
                            BubblySecondaryButton(
                                text = "Wipe",
                                icon = Icons.Default.Delete,
                                accentColor = BubblyColors.CrimsonAlert,
                                onClick = { showWipeConfirm = true }
                            )
                        }
                    }
                }

                // Owner Voice Authentication Settings
                BubblyGlassCard(accentColor = BubblyColors.NeonCyan) {
                    BubblySectionHeader(
                        title = "Owner Voice Authentication",
                        subtitle = "Active on-device CAM++ speaker verification gate",
                        icon = Icons.Default.Security
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SecurityToggleRow(
                        title = "Require Owner Voice Authentication",
                        description = "Blocks unauthorized speakers from running sensitive phone commands.",
                        checked = policy.voiceAuthEnabled,
                        onCheckedChange = { applyPolicyChange(policy.copy(voiceAuthEnabled = it)) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Similarity Threshold: ${(draftSimilarity * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = BubblyColors.NeonCyan
                    )
                    Text(
                        text = "Higher values enforce stricter owner speaker matching.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )
                    Slider(
                        value = draftSimilarity,
                        onValueChange = { draftSimilarity = it },
                        onValueChangeFinished = { applyPolicyChange(policy.copy(similarityThreshold = draftSimilarity)) },
                        valueRange = 0.45f..0.90f,
                        colors = SliderDefaults.colors(
                            thumbColor = BubblyColors.NeonCyan,
                            activeTrackColor = BubblyColors.ElectricBlue
                        )
                    )

                    SecurityToggleRow(
                        title = "Anti-Spoof & Anti-Replay Checks",
                        description = "Rejects low-quality, flat-spectrum, or duplicate replayed audio.",
                        checked = policy.antiSpoofEnabled,
                        onCheckedChange = { applyPolicyChange(policy.copy(antiSpoofEnabled = it)) }
                    )

                    if (policy.antiSpoofEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Anti-Spoof Sensitivity: ${(draftAntiSpoof * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = BubblyColors.SoftLavender
                        )
                        Slider(
                            value = draftAntiSpoof,
                            onValueChange = { draftAntiSpoof = it },
                            onValueChangeFinished = { applyPolicyChange(policy.copy(antiSpoofSensitivity = draftAntiSpoof)) },
                            valueRange = 0.25f..0.90f,
                            colors = SliderDefaults.colors(
                                thumbColor = BubblyColors.SoftLavender,
                                activeTrackColor = BubblyColors.HyperViolet
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    SecurityToggleRow(
                        title = "Require Neural Anti-Spoof (AASIST)",
                        description = if (neuralPadBackendAvailable) {
                            "Requires verified AASIST ONNX Presentation Attack Detection before allowing voice verification."
                        } else {
                            "AASIST runtime (ai.onnxruntime.OrtEnvironment) is unavailable alongside sherpa-onnx-1.13.2.aar. Enabling fails closed (denies voice verification until linked)."
                        },
                        checked = policy.requireNeuralPad,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireNeuralPad = it)) }
                    )
                }

                // Lockout Policy
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "Lockout & Cooldown Policy",
                        subtitle = "Cooldown after repeated failed voice attempts",
                        icon = Icons.Default.Lock
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Max Failed Attempts Before Cooldown: ${policy.maxFailedAttempts}",
                        style = MaterialTheme.typography.labelLarge,
                        color = BubblyColors.TextPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 3, 4, 5).forEach { count ->
                            FilterChip(
                                selected = policy.maxFailedAttempts == count,
                                onClick = { applyPolicyChange(policy.copy(maxFailedAttempts = count)) },
                                label = { Text("$count") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BubblyColors.HyperViolet.copy(alpha = 0.28f),
                                    selectedLabelColor = BubblyColors.NeonCyan
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Cooldown Duration: ${policy.lockoutCooldownSeconds}s",
                        style = MaterialTheme.typography.labelLarge,
                        color = BubblyColors.TextPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 60, 120, 180).forEach { seconds ->
                            FilterChip(
                                selected = policy.lockoutCooldownSeconds == seconds,
                                onClick = { applyPolicyChange(policy.copy(lockoutCooldownSeconds = seconds)) },
                                label = { Text("${seconds}s") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BubblyColors.HyperViolet.copy(alpha = 0.28f),
                                    selectedLabelColor = BubblyColors.NeonCyan
                                )
                            )
                        }
                    }
                }

                // Biometric Fallback Card
                BubblyGlassCard(accentColor = BubblyColors.EmeraldSuccess) {
                    BubblySectionHeader(
                        title = "Android Biometric Fallback",
                        subtitle = "Active BiometricPrompt fallback & profile-wipe guard",
                        icon = Icons.Default.Fingerprint
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    BubblyStatusPill(
                        text = biometricCapability.first,
                        color = if (biometricCapability.second) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                        icon = Icons.Default.Fingerprint
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SecurityToggleRow(
                        title = "Allow Biometric Fallback",
                        description = "Prompts Android BiometricPrompt when voice verification fails. Authenticates an enrolled device biometric or screen lock, not a specific person.",
                        checked = policy.biometricFallbackEnabled,
                        onCheckedChange = { applyPolicyChange(policy.copy(biometricFallbackEnabled = it)) }
                    )
                    SecurityToggleRow(
                        title = "Allow Device PIN / Pattern / Password Fallback",
                        description = "Permits Android screen-lock credential fallback (API 30+) when biometrics fail or are unavailable.",
                        checked = policy.allowDeviceCredentialFallback,
                        onCheckedChange = { applyPolicyChange(policy.copy(allowDeviceCredentialFallback = it)) }
                    )
                    SecurityToggleRow(
                        title = "Require Strong Biometric Only (Class 3)",
                        description = "Restricts biometric prompts to BIOMETRIC_STRONG hardware (e.g., Class 3 fingerprint/3D face).",
                        checked = policy.requireStrongBiometricOnly,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireStrongBiometricOnly = it)) }
                    )
                }

                // Explicit Action Confirmation Rules
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Action Confirmation Policy",
                        subtitle = "Independent of the AI model",
                        icon = Icons.Default.VerifiedUser
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SecurityToggleRow(
                        title = "Confirm Phone Calls",
                        description = "Ask before placing outgoing phone calls.",
                        checked = policy.requireConfirmationForCalls,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireConfirmationForCalls = it)) }
                    )
                    SecurityToggleRow(
                        title = "Confirm SMS Messages",
                        description = "Ask before sending any SMS message.",
                        checked = policy.requireConfirmationForSms,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireConfirmationForSms = it)) }
                    )
                    SecurityToggleRow(
                        title = "Confirm App Launches",
                        description = "Ask before opening external apps by voice.",
                        checked = policy.requireConfirmationForAppLaunch,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireConfirmationForAppLaunch = it)) }
                    )
                    SecurityToggleRow(
                        title = "Authorize Alarms & Navigation",
                        description = "Require owner voice or biometric verification before alarms/navigation.",
                        checked = policy.requireAuthForNavigationAndAlarms,
                        onCheckedChange = { applyPolicyChange(policy.copy(requireAuthForNavigationAndAlarms = it)) }
                    )
                }

                wipeFeedback?.let { msg ->
                    BubblyGlassCard(accentColor = BubblyColors.AmberWarning) {
                        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = BubblyColors.AmberWarning)
                    }
                }

                // Privacy & AI Memory Context Sharing
                BubblyGlassCard(accentColor = BubblyColors.SoftLavender) {
                    BubblySectionHeader(
                        title = "AI Privacy & Local Data",
                        subtitle = "Opt-in memory sharing & secure one-tap wipe",
                        icon = Icons.Default.Psychology
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SecurityToggleRow(
                        title = "Share Preferences with AI (Opt-in)",
                        description = "Off by default. Shares only sanitized PREFERENCE entries wrapped in a data-only prompt fence; never sends contacts or notes.",
                        checked = sharePreferencesWithAi,
                        onCheckedChange = onUpdateSharePreferencesWithAi
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    BubblySecondaryButton(
                        text = if (isWipingAll) "Wiping Local Data..." else "Wipe ALL Local BUBBLY Data",
                        icon = Icons.Default.DeleteForever,
                        accentColor = BubblyColors.CrimsonAlert,
                        enabled = !isWipingAll,
                        onClick = { showFullWipeConfirm = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Redacted Security Audit Log
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Recent Security Activity",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = "AES-256-GCM encrypted Room audit log (max 100 entries; no audio, transcripts, or keys).",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        if (auditEntries.isNotEmpty()) {
                            TextButton(onClick = onClearAuditLog) {
                                Text("Clear", color = BubblyColors.NeonCyan)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (auditEntries.isEmpty()) {
                        Text(
                            text = "No security events recorded in this session yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = BubblyColors.TextMuted
                        )
                    } else {
                        val formatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                        auditEntries.take(12).forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${entry.eventType} · ${entry.outcome}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (entry.outcome) {
                                            "VERIFIED_OWNER", "GRANTED", "ALLOWED" -> BubblyColors.EmeraldSuccess
                                            "DENIED", "LOCKED_OUT", "REJECTED_SPEAKER", "SPOOF_OR_REPLAY", "WIPED" -> BubblyColors.CrimsonAlert
                                            else -> BubblyColors.NeonCyan
                                        }
                                    )
                                    Text(
                                        text = entry.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = BubblyColors.TextSecondary
                                    )
                                }
                                Text(
                                    text = formatter.format(Date(entry.timestampMillis)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BubblyColors.TextMuted
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (pendingNoLockWeakeningPolicy != null) {
        val candidate = pendingNoLockWeakeningPolicy!!
        AlertDialog(
            onDismissRequest = {
                pendingNoLockWeakeningPolicy = null
                revertDrafts()
            },
            title = { Text("Weakening Security Without Device Lock") },
            text = {
                Text(
                    "No Android biometric or screen lock (PIN/pattern/password) is configured on this device. Weakening this setting lowers BUBBLY's protection. Are you sure you want to apply it?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingNoLockWeakeningPolicy = null
                        wipeFeedback = null
                        onUpdatePolicy(candidate)
                    }
                ) {
                    Text("Apply Change", color = BubblyColors.AmberWarning)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingNoLockWeakeningPolicy = null
                        revertDrafts()
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Wipe Voice Profile") },
            text = {
                Text(
                    if (biometricCapability.second) {
                        "Delete the encrypted owner voice profile? You will be prompted to verify an enrolled device biometric or screen lock before wiping. Sensitive actions will fail closed until re-enrolled."
                    } else {
                        "Policy guard: no device biometric or screen lock is enrolled. Set a screen lock in Android Settings before deleting an active voice profile."
                    }
                )
            },
            confirmButton = {
                if (biometricCapability.second) {
                    TextButton(
                        onClick = {
                            showWipeConfirm = false
                            val activity = context.findFragmentActivity()
                            if (activity != null) {
                                securityRuntime.biometricAuthManager.authenticate(
                                    activity = activity,
                                    title = "Confirm Voice Profile Wipe",
                                    subtitle = "BUBBLY Security Guard",
                                    description = "Verify to overwrite and delete the encrypted owner voice template.\n${AndroidBiometricAuthManager.HONEST_DISCLOSURE}",
                                    requireStrongOnly = policy.requireStrongBiometricOnly,
                                    allowDeviceCredential = policy.allowDeviceCredentialFallback,
                                    onOutcome = { outcome ->
                                        when (outcome) {
                                            is BiometricOutcome.Success -> {
                                                wipeFeedback = null
                                                onClearVoiceProfile()
                                            }
                                            is BiometricOutcome.Cancelled -> {
                                                wipeFeedback = "Voice profile wipe cancelled."
                                            }
                                            is BiometricOutcome.Failed -> {
                                                wipeFeedback = "Device authentication failed: ${outcome.message}"
                                            }
                                            is BiometricOutcome.Unavailable -> {
                                                wipeFeedback = "Device authentication unavailable: ${outcome.reason}"
                                            }
                                        }
                                    }
                                )
                            } else {
                                wipeFeedback = "Unable to launch device authentication prompt."
                            }
                        }
                    ) {
                        Text("Verify & Wipe", color = BubblyColors.CrimsonAlert)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showFullWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showFullWipeConfirm = false },
            title = { Text("Wipe ALL Local BUBBLY Data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Permanently deletes encrypted chats, attachments, saved memories, reminders, audit logs, owner voice profile, replay cache, API keys, and preferences."
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = wipeIncludeModels,
                            onCheckedChange = { wipeIncludeModels = it },
                            colors = CheckboxDefaults.colors(checkedColor = BubblyColors.CrimsonAlert)
                        )
                        Text(
                            text = "Also delete downloaded ML models",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showFullWipeConfirm = false
                        val runWipe = {
                            isWipingAll = true
                            onWipeAllLocalData(wipeIncludeModels) { ok ->
                                isWipingAll = false
                                wipeFeedback = if (ok) {
                                    "All local BUBBLY data wiped successfully."
                                } else {
                                    "Local wipe completed with warnings. Check device storage."
                                }
                            }
                        }
                        val activity = context.findFragmentActivity()
                        if (biometricCapability.second && activity != null) {
                            securityRuntime.biometricAuthManager.authenticate(
                                activity = activity,
                                title = "Confirm Full Local Wipe",
                                subtitle = "BUBBLY Data Destruction Guard",
                                description = "Verify to erase all local BUBBLY data, keys, and voice templates.\n${AndroidBiometricAuthManager.HONEST_DISCLOSURE}",
                                requireStrongOnly = policy.requireStrongBiometricOnly,
                                allowDeviceCredential = policy.allowDeviceCredentialFallback,
                                onOutcome = { outcome ->
                                    when (outcome) {
                                        is BiometricOutcome.Success -> runWipe()
                                        is BiometricOutcome.Cancelled -> wipeFeedback = "Full data wipe cancelled."
                                        is BiometricOutcome.Failed -> wipeFeedback = "Authentication failed: ${outcome.message}"
                                        is BiometricOutcome.Unavailable -> wipeFeedback = "Authentication unavailable: ${outcome.reason}"
                                    }
                                }
                            )
                        } else if (!isVoiceProfileEnrolled) {
                            runWipe()
                        } else {
                            wipeFeedback = "Full wipe blocked: set a device biometric or screen lock in Android Settings first."
                        }
                    }
                ) {
                    Text(
                        if (biometricCapability.second) "Verify & Wipe All" else "Wipe All",
                        color = BubblyColors.CrimsonAlert
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showFullWipeConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SecurityToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BubblyColors.TextPrimary
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = BubblyColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = BubblyColors.SpaceBlack,
                checkedTrackColor = BubblyColors.NeonCyan,
                uncheckedThumbColor = BubblyColors.TextSecondary,
                uncheckedTrackColor = BubblyColors.MidnightNavy
            )
        )
    }
}
