package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val NfCardDarkColorScheme = darkColorScheme(
    primary = CyanPulse,
    onPrimary = OnCyanDark,
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = CyanPulse,
    secondary = EmeraldSignal,
    onSecondary = Color(0xFF022C22),
    secondaryContainer = EmeraldContainerDark,
    onSecondaryContainer = Color(0xFF6EE7B7),
    tertiary = AmberChip,
    onTertiary = Color(0xFF2B1800),
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = Color(0xFFFCD34D),
    error = CoralAlert,
    onError = Color.White,
    errorContainer = CoralContainerDark,
    onErrorContainer = Color(0xFFFCA5A5),
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = SlateSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle
)

private val NfCardLightColorScheme = lightColorScheme(
    primary = CyanStudioPrimary,
    onPrimary = Color.White,
    primaryContainer = CyanStudioContainer,
    onPrimaryContainer = OnCyanStudioContainer,
    secondary = TealStudioSecondary,
    onSecondary = Color.White,
    secondaryContainer = TealStudioContainer,
    onSecondaryContainer = OnTealStudioContainer,
    tertiary = AmberStudioTertiary,
    onTertiary = Color.White,
    tertiaryContainer = AmberStudioContainer,
    onTertiaryContainer = OnAmberStudioContainer,
    error = CoralAlert,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = StudioLightBg,
    onBackground = TextPrimaryLight,
    surface = StudioLightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = StudioLightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    outline = StudioLightOutline,
    outlineVariant = Color(0xFFE2E8F0)
)

val NfCardShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NfCardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NfCardDarkColorScheme else NfCardLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = NfCardTypography,
        shapes = NfCardShapes,
        content = content
    )
}
