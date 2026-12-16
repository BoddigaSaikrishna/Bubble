package com.app.assistant.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Core color tokens for BUBBLY's futuristic dark navy, electric blue, and violet design system.
 */
object BubblyColors {
    val SpaceBlack = Color(0xFF050814)
    val MidnightNavy = Color(0xFF0A1026)
    val DeepCard = Color(0xFF101936)
    val ElevatedCard = Color(0xFF162247)
    val GlassBorder = Color(0xFF263870)

    val ElectricBlue = Color(0xFF2979FF)
    val NeonCyan = Color(0xFF00D2FF)
    val HyperViolet = Color(0xFF7C4DFF)
    val SoftLavender = Color(0xFFA855F7)

    val EmeraldSuccess = Color(0xFF00E676)
    val AmberWarning = Color(0xFFFFB300)
    val CrimsonAlert = Color(0xFFFF4D6D)

    val TextPrimary = Color(0xFFF3F6FF)
    val TextSecondary = Color(0xFFA0AECB)
    val TextMuted = Color(0xFF6B7B9E)
}

private val BubblyDarkColorScheme = darkColorScheme(
    primary = BubblyColors.NeonCyan,
    onPrimary = BubblyColors.SpaceBlack,
    primaryContainer = BubblyColors.ElectricBlue.copy(alpha = 0.24f),
    onPrimaryContainer = BubblyColors.TextPrimary,
    secondary = BubblyColors.HyperViolet,
    onSecondary = BubblyColors.TextPrimary,
    secondaryContainer = BubblyColors.HyperViolet.copy(alpha = 0.24f),
    onSecondaryContainer = BubblyColors.TextPrimary,
    tertiary = BubblyColors.SoftLavender,
    onTertiary = BubblyColors.SpaceBlack,
    background = BubblyColors.SpaceBlack,
    onBackground = BubblyColors.TextPrimary,
    surface = BubblyColors.MidnightNavy,
    onSurface = BubblyColors.TextPrimary,
    surfaceVariant = BubblyColors.DeepCard,
    onSurfaceVariant = BubblyColors.TextSecondary,
    surfaceContainerLowest = BubblyColors.SpaceBlack,
    surfaceContainerLow = BubblyColors.MidnightNavy,
    surfaceContainer = BubblyColors.DeepCard,
    surfaceContainerHigh = BubblyColors.ElevatedCard,
    surfaceContainerHighest = Color(0xFF1D2C59),
    outline = BubblyColors.GlassBorder,
    outlineVariant = BubblyColors.GlassBorder.copy(alpha = 0.55f),
    error = BubblyColors.CrimsonAlert,
    onError = BubblyColors.TextPrimary,
    errorContainer = BubblyColors.CrimsonAlert.copy(alpha = 0.18f),
    onErrorContainer = Color(0xFFFFB3C1)
)

val BubblyTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.3.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp
    )
)

/**
 * Applies BUBBLY's dark futuristic Material 3 theme.
 */
@Composable
fun BubblyTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = BubblyDarkColorScheme,
        typography = BubblyTypography,
        content = content
    )
}
