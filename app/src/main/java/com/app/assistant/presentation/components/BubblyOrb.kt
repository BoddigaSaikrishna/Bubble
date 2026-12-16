package com.app.assistant.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.AssistantStatus
import com.app.assistant.presentation.theme.BubblyColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated futuristic central AI orb reactive to [AssistantStatus] and voice [audioAmplitude].
 */
@Composable
fun BubblyOrb(
    status: AssistantStatus,
    audioAmplitude: Float = 0f,
    size: Dp = 176.dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "bubblyOrbTransition")

    val primaryGlow by animateColorAsState(
        targetValue = when (status) {
            AssistantStatus.IDLE -> BubblyColors.ElectricBlue
            AssistantStatus.WAKE_WORD_ARMED -> BubblyColors.NeonCyan.copy(alpha = 0.85f)
            AssistantStatus.LISTENING -> BubblyColors.NeonCyan
            AssistantStatus.AUTHENTICATING -> BubblyColors.AmberWarning
            AssistantStatus.THINKING -> BubblyColors.HyperViolet
            AssistantStatus.SPEAKING -> BubblyColors.NeonCyan
            AssistantStatus.BIOMETRIC_REQUIRED -> BubblyColors.AmberWarning
            AssistantStatus.LOCKED_OUT -> BubblyColors.CrimsonAlert
        },
        animationSpec = tween(400),
        label = "primaryGlow"
    )

    val secondaryGlow by animateColorAsState(
        targetValue = when (status) {
            AssistantStatus.IDLE -> BubblyColors.HyperViolet
            AssistantStatus.WAKE_WORD_ARMED -> BubblyColors.ElectricBlue
            AssistantStatus.LISTENING -> BubblyColors.ElectricBlue
            AssistantStatus.AUTHENTICATING -> BubblyColors.ElectricBlue
            AssistantStatus.THINKING -> BubblyColors.SoftLavender
            AssistantStatus.SPEAKING -> BubblyColors.HyperViolet
            AssistantStatus.BIOMETRIC_REQUIRED -> BubblyColors.HyperViolet
            AssistantStatus.LOCKED_OUT -> Color(0xFFFF758F)
        },
        animationSpec = tween(400),
        label = "secondaryGlow"
    )

    val smoothAmp by animateFloatAsState(
        targetValue = if (status == AssistantStatus.LISTENING) audioAmplitude.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "smoothAmp"
    )

    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (status) {
                    AssistantStatus.THINKING -> 2200
                    AssistantStatus.AUTHENTICATING -> 1800
                    AssistantStatus.LISTENING -> 3800
                    else -> 7000
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbitAngle"
    )

    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breatheScale"
    )

    val eqPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "eqPhase"
    )

    val clickableModifier = if (onClick != null) {
        Modifier
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "BUBBLY orb status: ${status.label}" }
            .then(clickableModifier),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val maxR = minOf(w, h) / 2f

            // Outer ambient halo
            val haloScale = if (status == AssistantStatus.LISTENING) 0.92f + 0.08f * smoothAmp else 0.9f * breatheScale
            val haloRadius = maxR * haloScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = 0.34f),
                        secondaryGlow.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = haloRadius
                ),
                radius = haloRadius,
                center = Offset(cx, cy)
            )

            // Dual orbital rings
            val outerRingRadius = maxR * 0.72f
            rotate(degrees = orbitAngle, pivot = Offset(cx, cy)) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            primaryGlow.copy(alpha = 0.9f),
                            secondaryGlow.copy(alpha = 0.9f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy)
                    ),
                    startAngle = 0f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(cx - outerRingRadius, cy - outerRingRadius),
                    size = Size(outerRingRadius * 2f, outerRingRadius * 2f),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            val innerRingRadius = maxR * 0.62f
            rotate(degrees = -orbitAngle * 1.3f, pivot = Offset(cx, cy)) {
                drawArc(
                    color = secondaryGlow.copy(alpha = 0.5f),
                    startAngle = 35f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(cx - innerRingRadius, cy - innerRingRadius),
                    size = Size(innerRingRadius * 2f, innerRingRadius * 2f),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Organic morphing liquid-plasma core
            val coreBaseRadius = maxR * (0.46f + 0.07f * smoothAmp) *
                if (status == AssistantStatus.IDLE) breatheScale else 1f
            val ripple1 = (2.5.dp.toPx() + 6.5.dp.toPx() * smoothAmp) *
                if (status == AssistantStatus.LOCKED_OUT) 0.3f else 1f
            val ripple2 = 1.8.dp.toPx() + 4.dp.toPx() * smoothAmp

            val corePath = Path()
            val steps = 72
            for (i in 0..steps) {
                val angle = (i * 2.0 * PI / steps).toFloat()
                val offsetR = ripple1 * sin(2f * angle + wavePhase) +
                    ripple2 * cos(3f * angle - wavePhase * 1.4f)
                val r = coreBaseRadius + offsetR
                val x = cx + r * cos(angle)
                val y = cy + r * sin(angle)
                if (i == 0) corePath.moveTo(x, y) else corePath.lineTo(x, y)
            }
            corePath.close()

            drawPath(
                path = corePath,
                brush = Brush.linearGradient(
                    colors = listOf(primaryGlow, secondaryGlow),
                    start = Offset(cx - coreBaseRadius, cy - coreBaseRadius),
                    end = Offset(cx + coreBaseRadius, cy + coreBaseRadius)
                )
            )

            // Specular highlight rim
            drawPath(
                path = corePath,
                color = Color.White.copy(alpha = 0.38f),
                style = Stroke(width = 1.2.dp.toPx())
            )

            // Inner state glyph (equalizer for Speaking / Thinking dots / Lock ring)
            when (status) {
                AssistantStatus.SPEAKING -> {
                    val barCount = 5
                    val barW = 3.5.dp.toPx()
                    val gap = 6.dp.toPx()
                    val startX = cx - ((barCount - 1) * gap) / 2f
                    for (i in 0 until barCount) {
                        val frac = 0.35f + 0.65f * ((sin(eqPhase + i * 1.1f) + 1f) / 2f)
                        val barH = maxR * 0.34f * frac
                        val x = startX + i * gap - barW / 2f
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.92f),
                            topLeft = Offset(x, cy - barH / 2f),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
                AssistantStatus.THINKING, AssistantStatus.AUTHENTICATING -> {
                    val dotCount = 3
                    val gap = 9.dp.toPx()
                    val startX = cx - gap
                    for (i in 0 until dotCount) {
                        val pulse = (sin(eqPhase + i * 1.3f) + 1f) / 2f
                        val r = 2.5.dp.toPx() + 2.dp.toPx() * pulse
                        drawCircle(
                            color = Color.White.copy(alpha = 0.6f + 0.4f * pulse),
                            radius = r,
                            center = Offset(startX + i * gap, cy)
                        )
                    }
                }
                AssistantStatus.LISTENING -> {
                    val barCount = 5
                    val barW = 3.dp.toPx()
                    val gap = 5.5.dp.toPx()
                    val startX = cx - ((barCount - 1) * gap) / 2f
                    for (i in 0 until barCount) {
                        val wave = (sin(wavePhase * 1.8f + i * 0.9f) + 1f) / 2f
                        val barH = 6.dp.toPx() + (maxR * 0.28f * (0.2f + 0.8f * smoothAmp) * wave)
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.9f),
                            topLeft = Offset(startX + i * gap - barW / 2f, cy - barH / 2f),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
                else -> {
                    // Inner luminous pupil
                    drawCircle(
                        color = Color.White.copy(alpha = 0.32f),
                        radius = coreBaseRadius * 0.38f,
                        center = Offset(cx, cy)
                    )
                }
            }
        }
    }
}
