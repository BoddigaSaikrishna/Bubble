package com.app.assistant.presentation.screens

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.theme.BubblyColors
import kotlinx.coroutines.launch

private data class OnboardingPageData(
    val title: String,
    val description: String,
    val highlight: String,
    val icon: ImageVector,
    val accent: Color,
    val orbStatus: AssistantStatus
)

/**
 * Multi-step onboarding introducing BUBBLY's voice authentication, biometrics, AI, and Android actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BubblyOnboardingScreen(
    onEnrollVoice: () -> Unit,
    onContinueToAssistant: () -> Unit
) {
    val pages = listOf(
        OnboardingPageData(
            title = "Meet BUBBLY",
            description = "A futuristic voice-first AI personal assistant designed for natural conversations, context memory, and real Android device control.",
            highlight = "Say \"Hey Bubbly\" or tap the orb anytime.",
            icon = Icons.Default.AutoAwesome,
            accent = BubblyColors.NeonCyan,
            orbStatus = AssistantStatus.IDLE
        ),
        OnboardingPageData(
            title = "Your Voice Is Your Key",
            description = "BUBBLY uses on-device speaker verification and anti-spoofing checks to distinguish your enrolled voice from other speakers before sensitive actions run.",
            highlight = "Encrypted local speaker templates — never uploaded.",
            icon = Icons.Default.GraphicEq,
            accent = BubblyColors.ElectricBlue,
            orbStatus = AssistantStatus.LISTENING
        ),
        OnboardingPageData(
            title = "Biometric Fallback & Safe Actions",
            description = "If your voice cannot be verified or you are in a noisy place, BUBBLY securely falls back to Android BiometricPrompt and asks confirmation for calls or messages.",
            highlight = "Zero arbitrary AI code execution. Allowlisted actions only.",
            icon = Icons.Default.Fingerprint,
            accent = BubblyColors.HyperViolet,
            orbStatus = AssistantStatus.AUTHENTICATING
        ),
        OnboardingPageData(
            title = "Your AI, Your Device",
            description = "Connect Gemini, Groq, OpenAI, Anthropic, or a local Ollama server — while keeping offline commands like alarms, calls, navigation, and app launch ready.",
            highlight = "Let's enroll your voice or jump straight in.",
            icon = Icons.Default.PhonelinkSetup,
            accent = BubblyColors.EmeraldSuccess,
            orbStatus = AssistantStatus.SPEAKING
        )
    )

    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()

    BubblyBackground {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "BUBBLY",
                        style = MaterialTheme.typography.titleMedium,
                        color = BubblyColors.NeonCyan
                    )
                    TextButton(onClick = onContinueToAssistant) {
                        Text("Skip", color = BubblyColors.TextSecondary)
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) { pageIndex ->
                    val page = pages[pageIndex]
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        BubblyOrb(
                            status = page.orbStatus,
                            audioAmplitude = if (page.orbStatus == AssistantStatus.LISTENING) 0.45f else 0f,
                            size = 160.dp
                        )
                        Spacer(modifier = Modifier.height(28.dp))
                        BubblyGlassCard(accentColor = page.accent) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = page.icon,
                                    contentDescription = null,
                                    tint = page.accent,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(
                                    text = page.title,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = BubblyColors.TextPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = page.description,
                                style = MaterialTheme.typography.bodyLarge,
                                color = BubblyColors.TextSecondary
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = page.highlight,
                                style = MaterialTheme.typography.labelLarge,
                                color = page.accent
                            )
                        }
                    }
                }

                // Pager indicator dots
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 16.dp)
                ) {
                    repeat(pages.size) { index ->
                        val active = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .size(width = if (active) 24.dp else 8.dp, height = 8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) BubblyColors.NeonCyan else BubblyColors.GlassBorder
                                )
                        )
                    }
                }

                if (pagerState.currentPage < pages.lastIndex) {
                    BubblyPrimaryButton(
                        text = "Next",
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        BubblyPrimaryButton(
                            text = "Enroll Owner Voice",
                            icon = Icons.Default.RecordVoiceOver,
                            onClick = onEnrollVoice,
                            modifier = Modifier.fillMaxWidth()
                        )
                        BubblySecondaryButton(
                            text = "Continue to BUBBLY",
                            onClick = onContinueToAssistant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Sensitive phone actions remain protected until owner voice enrollment or device biometric unlock.",
                            style = MaterialTheme.typography.bodySmall,
                            color = BubblyColors.TextMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
