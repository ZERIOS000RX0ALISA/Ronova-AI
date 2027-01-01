package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val LocalRonovaPalette = staticCompositionLocalOf { paletteForMode(RonovaThemeMode.CRIMSON) }

val ronovaPalette: RonovaPalette
    @Composable
    get() = LocalRonovaPalette.current

private fun buildDarkColorScheme(palette: RonovaPalette): ColorScheme {
    val onAccent = if (palette.mode == RonovaThemeMode.PURE_MONOCHROME ||
        palette.mode == RonovaThemeMode.OBSIDIAN_GOLD ||
        palette.mode == RonovaThemeMode.ARCTIC_FOCUS
    ) {
        Color(0xFF0A0A0D)
    } else {
        palette.textPrimary
    }
    return darkColorScheme(
        primary = palette.accent,
        onPrimary = onAccent,
        primaryContainer = palette.accentMuted,
        onPrimaryContainer = palette.textPrimary,
        secondary = GazeGold,
        onSecondary = palette.background,
        secondaryContainer = palette.surfaceElevated,
        onSecondaryContainer = GazeGold,
        tertiary = palette.accentFlare,
        onTertiary = onAccent,
        tertiaryContainer = palette.accentMuted,
        onTertiaryContainer = palette.textPrimary,
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surfaceCard,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textMuted,
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.surfaceCard,
        surfaceContainer = palette.surfaceCard,
        surfaceContainerHigh = palette.surfaceElevated,
        surfaceContainerHighest = palette.surfaceElevated,
        outline = palette.borderSubtle,
        outlineVariant = palette.borderSubtle,
        error = StatusErrorCrimson,
        onError = Color.White,
        errorContainer = RonovaCrimsonMuted,
        onErrorContainer = palette.textPrimary
    )
}

private fun buildLightColorScheme(palette: RonovaPalette): ColorScheme = lightColorScheme(
    primary = palette.accent,
    onPrimary = LightSurface,
    primaryContainer = LightSurfaceElevated,
    onPrimaryContainer = palette.accentMuted,
    secondary = GazeGold,
    onSecondary = LightOnBackground,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = palette.accent,
    tertiary = palette.accentFlare,
    onTertiary = LightSurface,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineSubtle,
    error = StatusErrorCrimson,
    onError = LightSurface
)

@Composable
fun RonovaTheme(
    darkTheme: Boolean = true,
    themeMode: RonovaThemeMode = RonovaThemeMode.CRIMSON,
    content: @Composable () -> Unit,
) {
    val palette = paletteForMode(themeMode)
    val colorScheme = if (darkTheme) buildDarkColorScheme(palette) else buildLightColorScheme(palette)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                @Suppress("DEPRECATION")
                window.statusBarColor = colorScheme.background.toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = colorScheme.background.toArgb()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalRonovaPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
