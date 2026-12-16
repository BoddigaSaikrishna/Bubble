package com.app.assistant.presentation.screens

import android.content.pm.PackageManager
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors

/**
 * Displays BUBBLY architecture, privacy commitments, on-device ML capabilities, and build info.
 */
@Composable
fun AboutBubblyScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val versionName = remember(context) {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.1"
        } catch (_: PackageManager.NameNotFoundException) {
            "2.1"
        } catch (_: Exception) {
            "2.1"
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
                title = "About BUBBLY",
                subtitle = "Personal AI Voice Assistant",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BubblyOrb(status = AssistantStatus.IDLE, size = 120.dp)
                Text(
                    text = "BUBBLY – Your Personal AI Assistant",
                    style = MaterialTheme.typography.titleLarge,
                    color = BubblyColors.TextPrimary
                )
                BubblyStatusPill(
                    text = "Version $versionName · Offline-First Architecture",
                    color = BubblyColors.NeonCyan,
                    icon = Icons.Default.AutoAwesome
                )

                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Security & Privacy Design",
                        subtitle = "Zero-trust AI execution boundary",
                        icon = Icons.Default.Lock
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    InfoBullet("Hardware Keystore AES-256-GCM encryption for conversations, attachments, and speaker templates.")
                    InfoBullet("Owner speaker verification runs locally before sensitive actions execute.")
                    InfoBullet("Android BiometricPrompt fallback for enrolled device biometrics when voice fails.")
                    InfoBullet("Strict action allowlist: AI models return structured intents, never executable code.")
                    InfoBullet("Raw voice samples are processed in memory and not retained after enrollment/verification.")
                }

                BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                    BubblySectionHeader(
                        title = "On-Device & Cloud Stack",
                        subtitle = "Modular multi-engine pipeline",
                        icon = Icons.Default.Memory
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    InfoBullet("Voice Pipeline: AudioRecord + AEC/NS/AGC + Silero VAD + Sherpa-ONNX")
                    InfoBullet("Speaker Verification & Wake Word: Sherpa-ONNX Runtime (local ONNX inference)")
                    InfoBullet("Local Intent Classification: MediaPipe TFLite + Structured Rules")
                    InfoBullet("AI Providers: Gemini, Groq, OpenAI, Anthropic, OpenRouter, DeepSeek, Ollama, Custom")
                    InfoBullet("Encrypted Persistence: Room + EncryptedSharedPreferences")
                }

                BubblyGlassCard(accentColor = BubblyColors.EmeraldSuccess) {
                    BubblySectionHeader(
                        title = "Permissions & Platform Policies",
                        icon = Icons.Default.VerifiedUser
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "BUBBLY respects Android runtime permissions, microphone foreground-service rules, and Notification Listener opt-in policies. Where an OS restriction prevents silent automation, BUBBLY safely opens the official Android screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = BubblyColors.TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun InfoBullet(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodySmall,
        color = BubblyColors.TextSecondary,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}
