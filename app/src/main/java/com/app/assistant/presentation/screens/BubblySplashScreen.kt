package com.app.assistant.presentation.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyOrb
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.theme.BubblyColors
import kotlinx.coroutines.delay

/**
 * Animated BUBBLY splash screen displaying the central glowing orb and security posture.
 */
@Composable
fun BubblySplashScreen(
    isOnboardingCompleted: Boolean,
    isAssistQuickLaunch: Boolean,
    onNavigateToOnboarding: () -> Unit,
    onNavigateToMain: () -> Unit
) {
    val contentAlpha = remember { Animatable(0f) }

    LaunchedEffect(isAssistQuickLaunch, isOnboardingCompleted) {
        if (isAssistQuickLaunch) {
            onNavigateToMain()
            return@LaunchedEffect
        }
        contentAlpha.animateTo(1f, animationSpec = tween(550))
        delay(950)
        if (isOnboardingCompleted) {
            onNavigateToMain()
        } else {
            onNavigateToOnboarding()
        }
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .alpha(contentAlpha.value),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            BubblyOrb(
                status = AssistantStatus.WAKE_WORD_ARMED,
                size = 188.dp
            )
            Spacer(modifier = Modifier.height(28.dp))
            Text(
                text = "BUBBLY",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 6.sp
                ),
                color = BubblyColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Your Personal AI Voice Assistant",
                style = MaterialTheme.typography.titleMedium,
                color = BubblyColors.NeonCyan,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            BubblyStatusPill(
                text = "Keystore Encrypted · Voice-First",
                color = BubblyColors.HyperViolet,
                icon = Icons.Default.Shield
            )
        }
    }
}
