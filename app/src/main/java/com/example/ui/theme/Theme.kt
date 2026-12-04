package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BoltiDarkColorScheme = darkColorScheme(
    primary = CoralPrimary,
    onPrimary = TextPrimary,
    primaryContainer = CoralContainer,
    onPrimaryContainer = TextPrimary,
    secondary = CyanAccent,
    onSecondary = StudioObsidian,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = TextPrimary,
    tertiary = VioletSecondary,
    onTertiary = StudioObsidian,
    tertiaryContainer = VioletContainer,
    onTertiaryContainer = TextPrimary,
    background = StudioObsidian,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHighlight,
    outline = StudioOutline,
    outlineVariant = StudioOutline,
    error = ErrorRed,
    onError = TextPrimary
)

val BoltiShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun BoltiPhotoTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = BoltiDarkColorScheme,
        typography = BoltiTypography,
        shapes = BoltiShapes,
        content = content
    )
}
