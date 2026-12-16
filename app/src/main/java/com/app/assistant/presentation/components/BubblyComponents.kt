package com.app.assistant.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.MicPrivacyState
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.QuickActionShortcut
import com.app.assistant.presentation.theme.BubblyColors

/**
 * Full-bleed dark space-navy gradient background with subtle electric blue and violet ambient glow.
 */
@Composable
fun BubblyBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        BubblyColors.SpaceBlack,
                        BubblyColors.MidnightNavy,
                        BubblyColors.SpaceBlack
                    )
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            BubblyColors.ElectricBlue.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(180f, 220f),
                        radius = 700f
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            BubblyColors.HyperViolet.copy(alpha = 0.13f),
                            Color.Transparent
                        ),
                        center = Offset(920f, 1500f),
                        radius = 800f
                    )
                )
        )
        content()
    }
}

/**
 * Translucent futuristic card with rounded corners and hairline electric-indigo border.
 */
@Composable
fun BubblyGlassCard(
    modifier: Modifier = Modifier,
    accentColor: Color = BubblyColors.GlassBorder,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val baseModifier = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Surface(
        modifier = baseModifier,
        shape = RoundedCornerShape(20.dp),
        color = BubblyColors.DeepCard.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Standard screen top bar for BUBBLY detail screens.
 */
@Composable
fun BubblyTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .background(BubblyColors.DeepCard, CircleShape)
                    .border(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.6f), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = BubblyColors.TextPrimary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = BubblyColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = BubblyColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

/**
 * Glowing privacy pill indicating exact live microphone capture status.
 */
@Composable
fun BubblyMicPrivacyPill(
    micState: MicPrivacyState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (dotColor, icon) = when (micState) {
        MicPrivacyState.OFF -> BubblyColors.TextMuted to Icons.Default.MicOff
        MicPrivacyState.MUTED -> BubblyColors.CrimsonAlert to Icons.Default.MicOff
        MicPrivacyState.ACTIVE_MANUAL -> BubblyColors.EmeraldSuccess to Icons.Default.Mic
        MicPrivacyState.ACTIVE_HANDS_FREE -> BubblyColors.NeonCyan to Icons.Default.Mic
        MicPrivacyState.WAKE_WORD_FOREGROUND -> BubblyColors.HyperViolet to Icons.Default.Mic
    }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = dotColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(dotColor, CircleShape)
            )
            Icon(
                imageVector = icon,
                contentDescription = micState.label,
                tint = dotColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = micState.label,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
                maxLines = 1
            )
        }
    }
}

/**
 * Compact status chip used for voice auth, permissions, and provider verification badges.
 */
@Composable
fun BubblyStatusPill(
    text: String,
    color: Color,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun BubblySectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = BubblyColors.NeonCyan,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BubblyColors.TextPrimary
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = BubblyColors.TextSecondary
            )
        }
    }
}

@Composable
fun BubblyPrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = BubblyColors.ElectricBlue,
            contentColor = Color.White,
            disabledContainerColor = BubblyColors.ElevatedCard,
            disabledContentColor = BubblyColors.TextMuted
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BubblySecondaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accentColor: Color = BubblyColors.NeonCyan,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (enabled) 0.55f else 0.25f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
        modifier = modifier
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun QuickActionChip(
    shortcut: QuickActionShortcut,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = BubblyColors.DeepCard.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                BubblyColors.ElectricBlue.copy(alpha = 0.28f),
                                BubblyColors.HyperViolet.copy(alpha = 0.28f)
                            )
                        ),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = shortcut.title,
                    tint = BubblyColors.NeonCyan,
                    modifier = Modifier.size(16.dp)
                )
            }
            Column {
                Text(
                    text = shortcut.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = BubblyColors.TextPrimary,
                    maxLines = 1
                )
                Text(
                    text = shortcut.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = BubblyColors.TextSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Inline authorization & explicit confirmation card shown before executing sensitive phone actions.
 */
@Composable
fun PendingActionConfirmationCard(
    pending: PendingActionRequest,
    onConfirm: () -> Unit,
    onVerifyBiometric: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (pending.isAuthorized) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning
    BubblyGlassCard(
        modifier = modifier,
        accentColor = accent
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (pending.isAuthorized) Icons.Default.Shield else Icons.Default.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = pending.title,
                style = MaterialTheme.typography.titleMedium,
                color = BubblyColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            BubblyStatusPill(
                text = if (pending.isAuthorized) "Authorized" else "Verification Needed",
                color = accent
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = pending.description,
            style = MaterialTheme.typography.bodyMedium,
            color = BubblyColors.TextSecondary
        )
        if (!pending.secondaryPayload.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = BubblyColors.MidnightNavy,
                border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.5f))
            ) {
                Text(
                    text = pending.secondaryPayload,
                    style = MaterialTheme.typography.bodySmall,
                    color = BubblyColors.TextPrimary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BubblySecondaryButton(
                text = "Cancel",
                onClick = onCancel,
                icon = Icons.Default.Close,
                accentColor = BubblyColors.CrimsonAlert,
                modifier = Modifier.weight(1f)
            )
            if (pending.isAuthorized) {
                BubblyPrimaryButton(
                    text = "Confirm",
                    onClick = onConfirm,
                    icon = Icons.Default.Check,
                    modifier = Modifier.weight(1f)
                )
            } else {
                BubblyPrimaryButton(
                    text = "Verify Biometric",
                    onClick = onVerifyBiometric,
                    icon = Icons.Default.Warning,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
