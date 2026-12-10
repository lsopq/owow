package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val SvitloDarkColorScheme = darkColorScheme(
    primary = AmberVolt,
    onPrimary = ObsidianBg,
    primaryContainer = AmberVoltDim,
    onPrimaryContainer = AmberVolt,
    secondary = PowerOnGreen,
    onSecondary = ObsidianBg,
    secondaryContainer = PowerOnGreenContainer,
    onSecondaryContainer = PowerOnGreen,
    error = PowerOffRed,
    onError = ObsidianBg,
    errorContainer = PowerOffRedContainer,
    onErrorContainer = PowerOffRed,
    background = ObsidianBg,
    onBackground = TextLightPrimary,
    surface = ObsidianSurface,
    onSurface = TextLightPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = TextLightSecondary,
    surfaceContainerHigh = ObsidianSurfaceElevated,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutline
)

private val SvitloLightColorScheme = lightColorScheme(
    primary = AmberVolt,
    onPrimary = TextDarkPrimary,
    primaryContainer = ColorTokens.LightAmberContainer,
    onPrimaryContainer = TextDarkPrimary,
    secondary = ColorTokens.LightGreen,
    onSecondary = LightSurface,
    secondaryContainer = ColorTokens.LightGreenContainer,
    onSecondaryContainer = ColorTokens.LightGreen,
    error = ColorTokens.LightRed,
    onError = LightSurface,
    errorContainer = ColorTokens.LightRedContainer,
    onErrorContainer = ColorTokens.LightRed,
    background = LightBg,
    onBackground = TextDarkPrimary,
    surface = LightSurface,
    onSurface = TextDarkPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = TextDarkSecondary,
    outline = LightOutline,
    outlineVariant = LightOutline
)

private object ColorTokens {
    val LightAmberContainer = androidx.compose.ui.graphics.Color(0xFFFFF1C2)
    val LightGreen = androidx.compose.ui.graphics.Color(0xFF0A8754)
    val LightGreenContainer = androidx.compose.ui.graphics.Color(0xFFD6F5E7)
    val LightRed = androidx.compose.ui.graphics.Color(0xFFD92D20)
    val LightRedContainer = androidx.compose.ui.graphics.Color(0xFFFEE4E2)
}

val SvitloShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun SvitloTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SvitloDarkColorScheme else SvitloLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = SvitloShapes,
        content = content
    )
}
