package com.app.assistant.presentation.screens

import androidx.biometric.BiometricManager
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
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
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
import com.app.assistant.domain.SecurityPolicyConfig
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import kotlin.math.roundToInt

/**
 * Configures BUBBLY owner voice authentication thresholds, anti-spoofing, lockout rules,
 * BiometricPrompt fallback, and explicit confirmation policies in EncryptedSharedPreferences.
 */
@Composable
fun SecuritySettingsScreen(
    policy: SecurityPolicyConfig,
    isVoiceProfileEnrolled: Boolean,
    lockoutRemainingSeconds: Long,
    onUpdatePolicy: (SecurityPolicyConfig) -> Unit,
    onOpenVoiceEnrollment: () -> Unit,
    onClearVoiceProfile: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val biometricCapability = remember(context) {
        val manager = BiometricManager.from(context)
        when (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)) {
            BiometricManager.BIOMETRIC_SUCCESS -> "Enrolled device biometric available" to true
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "No fingerprint or face enrolled in Android Settings" to false
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "No biometric hardware on this device" to false
            else -> "Biometric hardware currently unavailable" to false
        }
    }
    var showWipeConfirm by remember { mutableStateOf(false) }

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
                        subtitle = "Speaker verification before sensitive actions (engine wired in Phase 4)",
                        icon = Icons.Default.Security
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SecurityToggleRow(
                        title = "Require Owner Voice Authentication",
                        description = "Blocks unauthorized speakers from running sensitive phone commands.",
                        checked = policy.voiceAuthEnabled,
                        onCheckedChange = { onUpdatePolicy(policy.copy(voiceAuthEnabled = it)) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Similarity Threshold: ${(policy.similarityThreshold * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = BubblyColors.NeonCyan
                    )
                    Text(
                        text = "Higher values enforce stricter owner speaker matching.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )
                    Slider(
                        value = policy.similarityThreshold,
                        onValueChange = { onUpdatePolicy(policy.copy(similarityThreshold = it)) },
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
                        onCheckedChange = { onUpdatePolicy(policy.copy(antiSpoofEnabled = it)) }
                    )

                    if (policy.antiSpoofEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Anti-Spoof Sensitivity: ${(policy.antiSpoofSensitivity * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = BubblyColors.SoftLavender
                        )
                        Slider(
                            value = policy.antiSpoofSensitivity,
                            onValueChange = { onUpdatePolicy(policy.copy(antiSpoofSensitivity = it)) },
                            valueRange = 0.25f..0.90f,
                            colors = SliderDefaults.colors(
                                thumbColor = BubblyColors.SoftLavender,
                                activeTrackColor = BubblyColors.HyperViolet
                            )
                        )
                    }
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
                                onClick = { onUpdatePolicy(policy.copy(maxFailedAttempts = count)) },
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
                                onClick = { onUpdatePolicy(policy.copy(lockoutCooldownSeconds = seconds)) },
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
                        subtitle = "BiometricPrompt verification (activated in Phase 5)",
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
                        description = "Prompts Android BiometricPrompt when voice verification fails. Authenticates an enrolled device biometric, not a specific person.",
                        checked = policy.biometricFallbackEnabled,
                        onCheckedChange = { onUpdatePolicy(policy.copy(biometricFallbackEnabled = it)) }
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
                        onCheckedChange = { onUpdatePolicy(policy.copy(requireConfirmationForCalls = it)) }
                    )
                    SecurityToggleRow(
                        title = "Confirm SMS Messages",
                        description = "Ask before sending any SMS message.",
                        checked = policy.requireConfirmationForSms,
                        onCheckedChange = { onUpdatePolicy(policy.copy(requireConfirmationForSms = it)) }
                    )
                    SecurityToggleRow(
                        title = "Confirm App Launches",
                        description = "Ask before opening external apps by voice.",
                        checked = policy.requireConfirmationForAppLaunch,
                        onCheckedChange = { onUpdatePolicy(policy.copy(requireConfirmationForAppLaunch = it)) }
                    )
                    SecurityToggleRow(
                        title = "Authorize Alarms & Navigation",
                        description = "Require owner voice or biometric verification before alarms/navigation.",
                        checked = policy.requireAuthForNavigationAndAlarms,
                        onCheckedChange = { onUpdatePolicy(policy.copy(requireAuthForNavigationAndAlarms = it)) }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("Wipe Voice Profile") },
            text = { Text("Delete the enrolled owner voice profile? Sensitive actions will require re-enrollment or biometric unlock.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirm = false
                        onClearVoiceProfile()
                    }
                ) {
                    Text("Wipe", color = BubblyColors.CrimsonAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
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
