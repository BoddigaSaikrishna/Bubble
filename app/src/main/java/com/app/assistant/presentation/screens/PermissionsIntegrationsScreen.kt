package com.app.assistant.presentation.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.app.assistant.domain.PermissionStatusItem
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.ui.screen.QrScannerDialog
import com.app.assistant.viewmodel.SettingsViewModel
import org.json.JSONObject

/**
 * Displays live Android permissions, Notification Listener status, Default Assistant link,
 * and third-party API integrations (YouTube Data v3, Open-Meteo Weather, Google Maps).
 */
@Composable
fun PermissionsIntegrationsScreen(
    settingsViewModel: SettingsViewModel,
    isDefaultAssistant: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var youtubeApiKey by rememberSaveable { mutableStateOf(settingsViewModel.loadYoutubeKey()) }
    var showQrScanner by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                settingsViewModel.checkDefaultAssistantStatus()
                refreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionItems = remember(refreshTrigger) {
        buildPermissionStatusItems(context)
    }
    val missingRuntimePermissions = remember(permissionItems) {
        permissionItems.filter { !it.isSpecialAccess && !it.isGranted && it.androidPermission != null }
            .mapNotNull { it.androidPermission }
            .toTypedArray()
    }

    val multiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTrigger++
    }
    val singlePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshTrigger++
    }

    val isNotificationAccessGranted = remember(refreshTrigger) {
        isNotificationListenerEnabled(context)
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "Permissions & Integrations",
                subtitle = "Runtime Permissions & Connected Services",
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
                // Runtime permissions summary + batch request
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Android Runtime Permissions",
                        subtitle = "BUBBLY requests only the permissions needed for active features",
                        icon = Icons.Default.Security
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    if (missingRuntimePermissions.isNotEmpty()) {
                        BubblyPrimaryButton(
                            text = "Grant ${missingRuntimePermissions.size} Missing Permission(s)",
                            onClick = { multiPermissionLauncher.launch(missingRuntimePermissions) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    } else {
                        BubblyStatusPill(
                            text = "All standard runtime permissions granted",
                            color = BubblyColors.EmeraldSuccess,
                            icon = Icons.Default.CheckCircle
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    permissionItems.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = BubblyColors.TextPrimary
                                )
                                Text(
                                    text = "${item.description} (${item.affectsFeatures})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BubblyColors.TextSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            if (item.isGranted) {
                                BubblyStatusPill(
                                    text = "Granted",
                                    color = BubblyColors.EmeraldSuccess,
                                    icon = Icons.Default.CheckCircle
                                )
                            } else {
                                BubblySecondaryButton(
                                    text = "Allow",
                                    onClick = {
                                        val perm = item.androidPermission
                                        if (perm != null) {
                                            singlePermissionLauncher.launch(perm)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    BubblySecondaryButton(
                        text = "Open Android App Settings",
                        icon = Icons.Default.Settings,
                        onClick = { openAppInfoSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Special OS Access: Notification Listener & Default Assistant
                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "System & Policy Access",
                        subtitle = "Special OS permissions managed by Android Settings",
                        icon = Icons.Default.Notifications
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notification Reader Access",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = "Required by Android policy for \"Read my notifications\". Kept in-memory only and never sent to external AI.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        BubblyStatusPill(
                            text = if (isNotificationAccessGranted) "Enabled" else "Off",
                            color = if (isNotificationAccessGranted) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning,
                            icon = if (isNotificationAccessGranted) Icons.Default.CheckCircle else Icons.Default.Warning
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    BubblySecondaryButton(
                        text = "Open Notification Access Settings",
                        onClick = { openNotificationListenerSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Default Digital Assistant",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = if (isDefaultAssistant) "BUBBLY is set as the default assistant." else "Set BUBBLY to launch via home button / power gesture.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        BubblyStatusPill(
                            text = if (isDefaultAssistant) "Active" else "Not Set",
                            color = if (isDefaultAssistant) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    BubblySecondaryButton(
                        text = "Open Default Assistant Settings",
                        onClick = { openDefaultAssistantSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Device & Cloud Integrations
                BubblyGlassCard(accentColor = BubblyColors.NeonCyan) {
                    BubblySectionHeader(
                        title = "Connected Integrations",
                        subtitle = "Credentials stored via Android Keystore EncryptedSharedPreferences",
                        icon = Icons.Default.Extension
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = youtubeApiKey,
                        onValueChange = {
                            youtubeApiKey = it
                            settingsViewModel.updateYoutubeApiKey(it)
                        },
                        label = { Text("YouTube Data API v3 Key") },
                        placeholder = { Text("Used for direct YouTube music lookup") },
                        visualTransformation = PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showQrScanner = true }) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = "Scan YouTube API Key",
                                    tint = BubblyColors.NeonCyan
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BubblyColors.NeonCyan,
                            unfocusedBorderColor = BubblyColors.GlassBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    IntegrationStatusRow("Weather Forecast", "Open-Meteo API + GMS Location (no key required)")
                    IntegrationStatusRow("Maps & Navigation", "Google Maps Intent (`google.navigation:`)")
                    IntegrationStatusRow("Alarms & Reminders", "Android Clock AlarmIntent + Local DB")
                    IntegrationStatusRow("App Launcher", "Official PackageManager MAIN/LAUNCHER lookup")
                    IntegrationStatusRow("SMS Compose & Send", "SmsManager (after confirmation) or Messages composer fallback")
                    IntegrationStatusRow(
                        "Notification Reader",
                        if (isNotificationAccessGranted) "Enabled · local in-memory buffer only" else "Off · enable Notification Reader Access above"
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onDismissRequest = { showQrScanner = false },
            onCodeScanned = { raw ->
                showQrScanner = false
                val trimmed = raw.trim()
                val extracted = try {
                    if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        val obj = JSONObject(trimmed)
                        listOf("youtube_api_key", "youtubeApiKey", "youtube_key", "youtubeKey")
                            .firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }
                    } else {
                        trimmed.takeIf { it.isNotBlank() }
                    }
                } catch (_: Exception) {
                    null
                }
                if (!extracted.isNullOrBlank()) {
                    youtubeApiKey = extracted
                    settingsViewModel.updateYoutubeApiKey(extracted)
                    Toast.makeText(context, "Imported YouTube API Key", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "No YouTube API key found in QR code", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun IntegrationStatusRow(name: String, detail: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = name, style = MaterialTheme.typography.bodyMedium, color = BubblyColors.TextPrimary)
            Text(text = detail, style = MaterialTheme.typography.bodySmall, color = BubblyColors.TextSecondary)
        }
        BubblyStatusPill(text = "Ready", color = BubblyColors.EmeraldSuccess)
    }
}

private fun buildPermissionStatusItems(context: Context): List<PermissionStatusItem> {
    fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val items = mutableListOf(
        PermissionStatusItem(
            id = "mic",
            title = "Microphone",
            description = "Voice commands, speech recognition & owner voice auth",
            androidPermission = Manifest.permission.RECORD_AUDIO,
            isGranted = granted(Manifest.permission.RECORD_AUDIO),
            affectsFeatures = "Voice & Hands-Free"
        ),
        PermissionStatusItem(
            id = "contacts",
            title = "Contacts",
            description = "Match spoken contact names locally",
            androidPermission = Manifest.permission.READ_CONTACTS,
            isGranted = granted(Manifest.permission.READ_CONTACTS),
            affectsFeatures = "Calls & SMS"
        ),
        PermissionStatusItem(
            id = "call",
            title = "Phone Calls",
            description = "Initiate outgoing calls after verification & confirmation",
            androidPermission = Manifest.permission.CALL_PHONE,
            isGranted = granted(Manifest.permission.CALL_PHONE),
            affectsFeatures = "Call Commands"
        ),
        PermissionStatusItem(
            id = "sms",
            title = "Send SMS",
            description = "Send text messages only after explicit user confirmation",
            androidPermission = Manifest.permission.SEND_SMS,
            isGranted = granted(Manifest.permission.SEND_SMS),
            affectsFeatures = "SMS Commands"
        ),
        PermissionStatusItem(
            id = "location",
            title = "Approximate Location",
            description = "Local weather forecasts without naming a city",
            androidPermission = Manifest.permission.ACCESS_COARSE_LOCATION,
            isGranted = granted(Manifest.permission.ACCESS_COARSE_LOCATION),
            affectsFeatures = "Weather"
        ),
        PermissionStatusItem(
            id = "camera",
            title = "Camera",
            description = "Live vision mode and QR key import",
            androidPermission = Manifest.permission.CAMERA,
            isGranted = granted(Manifest.permission.CAMERA),
            affectsFeatures = "Vision & QR"
        )
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        items.add(
            PermissionStatusItem(
                id = "notifications",
                title = "Post Notifications",
                description = "Foreground service controls for screen/wake-word mode",
                androidPermission = Manifest.permission.POST_NOTIFICATIONS,
                isGranted = granted(Manifest.permission.POST_NOTIFICATIONS),
                affectsFeatures = "Foreground Services"
            )
        )
    }
    return items
}

private fun isNotificationListenerEnabled(context: Context): Boolean {
    val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
    return flat.split(":").any { it.contains(context.packageName) }
}

private fun openNotificationListenerSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        openAppInfoSettings(context)
    }
}

private fun openDefaultAssistantSettings(context: Context) {
    val candidates = listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        } catch (_: Exception) {
            // Try next fallback
        }
    }
}

private fun openAppInfoSettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Exception) {
        // Ignore if unavailable
    }
}
