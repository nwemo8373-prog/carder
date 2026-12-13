package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NegmDarkColorScheme = darkColorScheme(
    primary = NegmCyan,
    onPrimary = NegmOnCyan,
    primaryContainer = NegmCyanContainer,
    onPrimaryContainer = NegmOnCyanContainer,
    secondary = NegmEmerald,
    onSecondary = NegmOnEmerald,
    secondaryContainer = NegmEmeraldContainer,
    onSecondaryContainer = NegmOnEmeraldContainer,
    tertiary = NegmViolet,
    onTertiary = NegmOnViolet,
    tertiaryContainer = NegmVioletContainer,
    onTertiaryContainer = NegmOnVioletContainer,
    background = NegmVoid,
    onBackground = NegmTextPrimary,
    surface = NegmSurface,
    onSurface = NegmTextPrimary,
    surfaceVariant = NegmSurfaceVariant,
    onSurfaceVariant = NegmTextSecondary,
    surfaceContainerHigh = NegmSurfaceHigh,
    outline = NegmOutline,
    outlineVariant = NegmOutline.copy(alpha = 0.5f),
    error = NegmError,
    onError = NegmOnError,
    errorContainer = NegmErrorContainer,
    onErrorContainer = NegmTextPrimary
)

private val NegmLightColorScheme = lightColorScheme(
    primary = NegmLightPrimary,
    secondary = NegmLightSecondary,
    tertiary = NegmLightTertiary,
    background = NegmLightBg,
    onBackground = NegmLightText,
    surface = NegmLightSurface,
    onSurface = NegmLightText,
    surfaceVariant = NegmLightSurfaceVariant,
    onSurfaceVariant = NegmLightTextSecondary
)

val NegmShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NegmAiTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NegmDarkColorScheme else NegmLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = NegmTypography,
        shapes = NegmShapes,
        content = content
    )
}
