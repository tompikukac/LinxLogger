package com.example.linxlogger.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * Fixed dark "Muted Wine" scheme — always dark, no wallpaper-based dynamic colour,
 * so the app looks the same on every phone and matches the burgundy notification.
 */
private val MutedWine = darkColorScheme(
    primary = Mauve,
    onPrimary = OnMauve,
    primaryContainer = MauveContainer,
    onPrimaryContainer = OnMauveContainer,
    secondary = Mauve,
    onSecondary = OnMauve,
    secondaryContainer = MauveContainer,      // NavigationBar selection pill
    onSecondaryContainer = OnMauveContainer,
    tertiary = Amber,
    onTertiary = OnAmber,
    background = Background,
    onBackground = TextPrimary,
    surface = Background,
    onSurface = TextPrimary,
    surfaceVariant = Card,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Background,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = SurfaceLow,            // NavigationBar
    surfaceContainerHigh = Card,
    surfaceContainerHighest = Card,           // Card
    surfaceBright = CardHigh,
    surfaceDim = Background,
    outline = Outline,
    outlineVariant = OutlineVariant,
    error = Coral,
    onError = OnCoral,
    errorContainer = CoralContainer,
    onErrorContainer = OnCoralContainer,
)

@Composable
fun LinxLoggerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MutedWine, typography = Typography, content = content)
}
