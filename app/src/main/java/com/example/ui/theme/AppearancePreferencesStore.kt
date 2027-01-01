package com.example.ui.theme

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RonovaThemeMode(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    CRIMSON(
        id = "crimson",
        displayName = "Crimson",
        subtitle = "Obsidian & crimson signature"
    ),
    OBSIDIAN_GOLD(
        id = "obsidian_gold",
        displayName = "Obsidian Gold",
        subtitle = "Pure OLED black & brushed gold"
    ),
    ABYSSAL_VIOLET(
        id = "abyssal_violet",
        displayName = "Abyssal Violet",
        subtitle = "Deep charcoal & violet aura"
    ),
    ARCTIC_FOCUS(
        id = "arctic_focus",
        displayName = "Arctic Focus",
        subtitle = "Dark slate & ice-blue focus"
    ),
    PURE_MONOCHROME(
        id = "pure_monochrome",
        displayName = "Pure Monochrome",
        subtitle = "High-contrast silver, zero glow"
    );

    companion object {
        fun fromId(raw: String?): RonovaThemeMode {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == norm || it.name.equals(norm, ignoreCase = true) }
                ?: CRIMSON
        }
    }
}

@Immutable
data class RonovaPalette(
    val mode: RonovaThemeMode,
    val background: Color,
    val surfaceCard: Color,
    val surfaceElevated: Color,
    val borderSubtle: Color,
    val accent: Color,
    val accentMuted: Color,
    val accentFlare: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val glowAlpha: Float,
    val backgroundHex: String,
    val surfaceHex: String,
    val borderHex: String,
    val accentHex: String,
    val flareHex: String,
    val textHex: String,
    val mutedHex: String
) {
    val glowEnabled: Boolean get() = glowAlpha > 0f
    val textSecondary: Color get() = textMuted
    val onAccent: Color
        get() = if (mode == RonovaThemeMode.PURE_MONOCHROME ||
            mode == RonovaThemeMode.OBSIDIAN_GOLD ||
            mode == RonovaThemeMode.ARCTIC_FOCUS
        ) {
            Color(0xFF0A0A0D)
        } else {
            Color.White
        }
}

fun paletteForMode(mode: RonovaThemeMode): RonovaPalette = when (mode) {
    RonovaThemeMode.CRIMSON -> RonovaPalette(
        mode = RonovaThemeMode.CRIMSON,
        background = Color(0xFF0B0B0D),
        surfaceCard = Color(0xFF141417),
        surfaceElevated = Color(0xFF1C1C21),
        borderSubtle = Color(0xFF26262C),
        accent = Color(0xFFDC2626),
        accentMuted = Color(0xFF241618),
        accentFlare = Color(0xFFEF4444),
        textPrimary = Color(0xFFEAECEF),
        textMuted = Color(0xFF8E9099),
        glowAlpha = 1f,
        backgroundHex = "#0B0B0D",
        surfaceHex = "#141417",
        borderHex = "#26262C",
        accentHex = "#DC2626",
        flareHex = "#EF4444",
        textHex = "#EAECEF",
        mutedHex = "#8E9099"
    )
    RonovaThemeMode.OBSIDIAN_GOLD -> RonovaPalette(
        mode = RonovaThemeMode.OBSIDIAN_GOLD,
        background = Color(0xFF000000),
        surfaceCard = Color(0xFF111111),
        surfaceElevated = Color(0xFF1A1914),
        borderSubtle = Color(0xFF2C2618),
        accent = Color(0xFFD4AF37),
        accentMuted = Color(0xFF241E0E),
        accentFlare = Color(0xFFC5A059),
        textPrimary = Color(0xFFF2EFE6),
        textMuted = Color(0xFF9B9584),
        glowAlpha = 0.85f,
        backgroundHex = "#000000",
        surfaceHex = "#111111",
        borderHex = "#2C2618",
        accentHex = "#D4AF37",
        flareHex = "#C5A059",
        textHex = "#F2EFE6",
        mutedHex = "#9B9584"
    )
    RonovaThemeMode.ABYSSAL_VIOLET -> RonovaPalette(
        mode = RonovaThemeMode.ABYSSAL_VIOLET,
        background = Color(0xFF0B0A10),
        surfaceCard = Color(0xFF151320),
        surfaceElevated = Color(0xFF1E1B2E),
        borderSubtle = Color(0xFF2E2845),
        accent = Color(0xFF9B5DE5),
        accentMuted = Color(0xFF231A38),
        accentFlare = Color(0xFF7B2CBF),
        textPrimary = Color(0xFFECEAF4),
        textMuted = Color(0xFF948FA8),
        glowAlpha = 1f,
        backgroundHex = "#0B0A10",
        surfaceHex = "#151320",
        borderHex = "#2E2845",
        accentHex = "#9B5DE5",
        flareHex = "#7B2CBF",
        textHex = "#ECEAF4",
        mutedHex = "#948FA8"
    )
    RonovaThemeMode.ARCTIC_FOCUS -> RonovaPalette(
        mode = RonovaThemeMode.ARCTIC_FOCUS,
        background = Color(0xFF0D1117),
        surfaceCard = Color(0xFF161B22),
        surfaceElevated = Color(0xFF21262D),
        borderSubtle = Color(0xFF30363D),
        accent = Color(0xFF58A6FF),
        accentMuted = Color(0xFF13263D),
        accentFlare = Color(0xFF38BDF8),
        textPrimary = Color(0xFFE6EDF3),
        textMuted = Color(0xFF8B949E),
        glowAlpha = 0.9f,
        backgroundHex = "#0D1117",
        surfaceHex = "#161B22",
        borderHex = "#30363D",
        accentHex = "#58A6FF",
        flareHex = "#38BDF8",
        textHex = "#E6EDF3",
        mutedHex = "#8B949E"
    )
    RonovaThemeMode.PURE_MONOCHROME -> RonovaPalette(
        mode = RonovaThemeMode.PURE_MONOCHROME,
        background = Color(0xFF000000),
        surfaceCard = Color(0xFF121212),
        surfaceElevated = Color(0xFF1E1E1E),
        borderSubtle = Color(0xFF2A2A2A),
        accent = Color(0xFFE5E5E5),
        accentMuted = Color(0xFF262626),
        accentFlare = Color(0xFFFFFFFF),
        textPrimary = Color(0xFFF5F5F5),
        textMuted = Color(0xFF8E8E93),
        glowAlpha = 0f,
        backgroundHex = "#000000",
        surfaceHex = "#121212",
        borderHex = "#2A2A2A",
        accentHex = "#E5E5E5",
        flareHex = "#FFFFFF",
        textHex = "#F5F5F5",
        mutedHex = "#8E8E93"
    )
}

class AppearancePreferencesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _themeMode = MutableStateFlow(
        RonovaThemeMode.fromId(prefs.getString(KEY_THEME_MODE, RonovaThemeMode.CRIMSON.id))
    )
    val themeMode: StateFlow<RonovaThemeMode> = _themeMode.asStateFlow()

    private val _showWelcomeArtwork = MutableStateFlow(
        prefs.getBoolean(KEY_SHOW_WELCOME_ARTWORK, true)
    )
    val showWelcomeArtwork: StateFlow<Boolean> = _showWelcomeArtwork.asStateFlow()

    fun setThemeMode(mode: RonovaThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.id).apply()
        _themeMode.value = mode
    }

    fun setShowWelcomeArtwork(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_WELCOME_ARTWORK, show).apply()
        _showWelcomeArtwork.value = show
    }

    companion object {
        private const val PREFS_NAME = "ronova_appearance_prefs"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_SHOW_WELCOME_ARTWORK = "show_welcome_artwork"

        @Volatile
        private var instance: AppearancePreferencesStore? = null

        fun getInstance(context: Context): AppearancePreferencesStore {
            return instance ?: synchronized(this) {
                instance ?: AppearancePreferencesStore(context).also { instance = it }
            }
        }

        internal fun resetInstanceForTesting() {
            instance = null
        }
    }
}
