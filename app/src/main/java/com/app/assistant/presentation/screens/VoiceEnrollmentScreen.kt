package com.app.assistant.presentation.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.domain.VoiceEnrollmentUiState
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guided voice enrollment screen for BUBBLY owner speaker verification.
 * Displays real microphone permission state, profile status, and guided phrase checklist.
 * Speaker embedding capture and Sherpa-ONNX inference are wired in Phase 4.
 */
@Composable
fun VoiceEnrollmentScreen(
    ownerDisplayName: String,
    isVoiceProfileEnrolled: Boolean,
    enrolledAtTimestamp: Long?,
    onClearVoiceProfile: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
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

    var targetSamples by remember { mutableIntStateOf(6) }
    val guidedSamples = remember(targetSamples) {
        VoiceEnrollmentUiState.defaultEnrollmentSamples(targetSamples)
    }
    var showDeleteDialog by remember { mutableStateOf(false) }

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
                    status = if (isVoiceProfileEnrolled) AssistantStatus.IDLE else AssistantStatus.AUTHENTICATING,
                    size = 132.dp
                )

                BubblyStatusPill(
                    text = if (isVoiceProfileEnrolled) "Voice Profile Stored" else "Voice Model & Capture Pending (Phase 4)",
                    color = if (isVoiceProfileEnrolled) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                    icon = if (isVoiceProfileEnrolled) Icons.Default.CheckCircle else Icons.Default.Info
                )

                // Honest status banner (never pretend voice auth is active before Phase 4)
                BubblyGlassCard(accentColor = BubblyColors.AmberWarning) {
                    BubblySectionHeader(
                        title = "Speaker Verification Pipeline Status",
                        subtitle = "Fail-closed security active",
                        icon = Icons.Default.Shield
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "On-device ECAPA-TDNN / Sherpa-ONNX speaker embedding download, quality validation, and live sample recording are scheduled for Phase 4. Until a verified voice model and owner template are configured, sensitive commands will not treat speech recognition as identity proof.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )
                    if (isVoiceProfileEnrolled && enrolledAtTimestamp != null) {
                        val formatted = remember(enrolledAtTimestamp) {
                            SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(enrolledAtTimestamp))
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Profile timestamp: $formatted",
                            style = MaterialTheme.typography.labelSmall,
                            color = BubblyColors.EmeraldSuccess
                        )
                    }
                }

                // Microphone permission check card (real runtime permission action)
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
                                    "RECORD_AUDIO granted for 16 kHz local voice capture."
                                } else {
                                    "Required to capture enrollment samples locally."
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

                // Target sample count configuration (5 - 8 samples)
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "Guided Voice Phrases ($targetSamples Samples)",
                        subtitle = "5–8 varied phrases improve speaker embedding stability",
                        icon = Icons.Default.RecordVoiceOver
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(5, 6, 7, 8).forEach { count ->
                            FilterChip(
                                selected = targetSamples == count,
                                onClick = { targetSamples = count },
                                label = { Text("$count samples") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BubblyColors.ElectricBlue.copy(alpha = 0.25f),
                                    selectedLabelColor = BubblyColors.NeonCyan
                                )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { if (isVoiceProfileEnrolled) 1f else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = BubblyColors.NeonCyan,
                        trackColor = BubblyColors.MidnightNavy
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    guidedSamples.forEach { sample ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = BubblyColors.MidnightNavy,
                            border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .background(BubblyColors.ElectricBlue.copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${sample.index + 1}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = BubblyColors.NeonCyan
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "\"${sample.promptPhrase}\"",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BubblyColors.TextPrimary
                                    )
                                    Text(
                                        text = "Awaiting Phase 4 local ONNX enrollment engine",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = BubblyColors.TextMuted
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = BubblyColors.TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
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
                    if (isVoiceProfileEnrolled) {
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
            text = { Text("Remove stored owner voice profile metadata and encrypted embeddings from this device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onClearVoiceProfile()
                    }
                ) {
                    Text("Delete", color = BubblyColors.CrimsonAlert)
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
