package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BixbyDarkColorScheme = darkColorScheme(
    primary = BixbyCyan,
    onPrimary = BixbyBlack,
    primaryContainer = BixbyElectricBlue,
    onPrimaryContainer = BixbySoftIce,
    secondary = BixbyDeepIndigo,
    onSecondary = BixbySoftIce,
    secondaryContainer = BixbySurfaceGlass,
    onSecondaryContainer = BixbySoftIce,
    tertiary = BixbyEmerald,
    onTertiary = BixbyBlack,
    background = BixbyBlack,
    onBackground = BixbySoftIce,
    surface = BixbyObsidian,
    onSurface = BixbySoftIce,
    surfaceVariant = BixbyMidnightNavy,
    onSurfaceVariant = BixbyMutedSlate,
    surfaceContainerLowest = BixbyBlack,
    surfaceContainerLow = BixbyObsidian,
    surfaceContainer = BixbyMidnightNavy,
    surfaceContainerHigh = BixbySurfaceElevated,
    surfaceContainerHighest = BixbySurfaceGlass,
    outline = BixbyOutline,
    outlineVariant = BixbySurfaceGlass,
    error = BixbyCoral,
    onError = BixbyBlack
)

val BixbyShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun BixbyTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = BixbyDarkColorScheme,
        typography = BixbyTypography,
        shapes = BixbyShapes,
        content = content
    )
}
