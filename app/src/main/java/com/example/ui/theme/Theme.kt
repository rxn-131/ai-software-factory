package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val ForgeDarkColorScheme = darkColorScheme(
    primary = Cyan400,
    onPrimary = Obsidian950,
    primaryContainer = Cyan900,
    onPrimaryContainer = Cyan400,
    secondary = Emerald400,
    onSecondary = Obsidian950,
    secondaryContainer = Emerald900,
    onSecondaryContainer = Emerald400,
    tertiary = Violet400,
    onTertiary = Obsidian950,
    tertiaryContainer = Violet900,
    onTertiaryContainer = Violet400,
    background = Obsidian900,
    onBackground = TextPrimary,
    surface = Slate850,
    onSurface = TextPrimary,
    surfaceVariant = Slate800,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Obsidian950,
    surfaceContainerLow = Slate850,
    surfaceContainer = Slate800,
    surfaceContainerHigh = Slate750,
    surfaceContainerHighest = Slate700,
    outline = BorderSubtle,
    outlineVariant = Slate700,
    error = Coral400,
    onError = Obsidian950,
    errorContainer = Coral900,
    onErrorContainer = Coral400
)

private val ForgeLightColorScheme = lightColorScheme(
    primary = Cyan500,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    background = LightSurface,
    onBackground = LightTextPrimary,
    surface = LightPanel,
    onSurface = LightTextPrimary,
    surfaceVariant = LightCard,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    error = Color(0xFFDC2626),
    onError = Color.White
)

val ForgeShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun ForgeLocalTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) ForgeDarkColorScheme else ForgeLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ForgeTypography,
        shapes = ForgeShapes,
        content = content
    )
}
