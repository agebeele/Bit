package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val BitDarkColorScheme = darkColorScheme(
    primary = BitCyan,
    onPrimary = BitObsidian,
    primaryContainer = BitCyanContainer,
    onPrimaryContainer = BitCyan,
    secondary = BitEmerald,
    onSecondary = BitObsidian,
    secondaryContainer = BitSurfaceHighlight,
    onSecondaryContainer = BitTextPrimary,
    tertiary = BitCoral,
    onTertiary = Color.White,
    tertiaryContainer = BitCoralContainer,
    onTertiaryContainer = BitCoral,
    background = BitObsidian,
    onBackground = BitTextPrimary,
    surface = BitSurface,
    onSurface = BitTextPrimary,
    surfaceVariant = BitSurfaceElevated,
    onSurfaceVariant = BitTextSecondary,
    surfaceContainerLowest = BitDeepNight,
    surfaceContainerLow = BitSurface,
    surfaceContainer = BitSurfaceElevated,
    surfaceContainerHigh = BitSurfaceHighlight,
    outline = BitBorderSubtle,
    outlineVariant = Color(0xFF1E2636),
    error = BitCoral,
    onError = Color.White
)

private val BitAmoledColorScheme = BitDarkColorScheme.copy(
    background = Color.Black,
    surface = Color(0xFF0A0D12),
    surfaceVariant = Color(0xFF121721),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080A0F),
    surfaceContainer = Color(0xFF111620),
    surfaceContainerHigh = Color(0xFF1A2230)
)

private val BitLightColorScheme = lightColorScheme(
    primary = BitLightCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF075985),
    secondary = BitEmerald,
    onSecondary = Color.White,
    tertiary = BitCoral,
    onTertiary = Color.White,
    background = BitLightBg,
    onBackground = BitLightText,
    surface = BitLightSurface,
    onSurface = BitLightText,
    surfaceVariant = BitLightSurfaceVar,
    onSurfaceVariant = BitLightTextSec,
    outline = Color(0xFFCBD5E1)
)

val BitShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun BitTheme(
    darkTheme: Boolean = true,
    amoledBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        darkTheme && amoledBlack -> BitAmoledColorScheme
        darkTheme -> BitDarkColorScheme
        else -> BitLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = BitTypography,
        shapes = BitShapes,
        content = content
    )
}
