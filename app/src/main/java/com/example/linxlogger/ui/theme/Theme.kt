package com.example.linxlogger.ui.theme

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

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
@OptIn(ExperimentalFoundationApi::class)
fun LinxLoggerTheme(content: @Composable () -> Unit) {
    // No stretch / glow when scrolling past the top or bottom (user, 2026-12-24): in other apps that pull
    // means "refresh", which this app doesn't offer (readings arrive by themselves every minute).
    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
        MaterialTheme(colorScheme = MutedWine, typography = Typography, content = content)
    }
}
