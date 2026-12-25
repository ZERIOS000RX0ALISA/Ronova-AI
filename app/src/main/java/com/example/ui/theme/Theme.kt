package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val RonovaDarkColorScheme = darkColorScheme(
    primary = RonovaCrimson,
    onPrimary = PaleSilverIvory,
    primaryContainer = RonovaCrimsonMuted,
    onPrimaryContainer = PaleSilverIvory,
    secondary = GazeGold,
    onSecondary = AbyssObsidian,
    secondaryContainer = ElevatedCrimsonSlate,
    onSecondaryContainer = GazeGold,
    tertiary = HorizonFlare,
    onTertiary = PaleSilverIvory,
    tertiaryContainer = RonovaCrimsonMuted,
    onTertiaryContainer = PaleSilverIvory,
    background = AbyssObsidian,
    onBackground = PaleSilverIvory,
    surface = SmokedCrimsonSlate,
    onSurface = PaleSilverIvory,
    surfaceVariant = ElevatedCrimsonSlate,
    onSurfaceVariant = MutedAsh,
    surfaceContainerLowest = AbyssObsidian,
    surfaceContainerLow = SmokedCrimsonSlate,
    surfaceContainer = SmokedCrimsonSlate,
    surfaceContainerHigh = ElevatedCrimsonSlate,
    surfaceContainerHighest = ElevatedCrimsonSlate,
    outline = CrimsonBorderSubtle,
    outlineVariant = CrimsonBorderSubtle,
    error = StatusErrorCrimson,
    onError = PaleSilverIvory,
    errorContainer = RonovaCrimsonMuted,
    onErrorContainer = PaleSilverIvory,
)

private val RonovaLightColorScheme = lightColorScheme(
    primary = RonovaCrimson,
    onPrimary = LightSurface,
    primaryContainer = LightSurfaceElevated,
    onPrimaryContainer = RonovaCrimsonMuted,
    secondary = GazeGold,
    onSecondary = LightOnBackground,
    secondaryContainer = LightSurfaceVariant,
    onSecondaryContainer = RonovaCrimson,
    tertiary = HorizonFlare,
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
    onError = LightSurface,
)

@Composable
fun RonovaTheme(
    darkTheme: Boolean = true, // Abyss-first dark aesthetic per Ronova design system
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) RonovaDarkColorScheme else RonovaLightColorScheme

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

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
