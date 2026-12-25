package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// =============================================================================
// Official Ronova Palette (Crimson & Obsidian Design System)
// =============================================================================
val AbyssObsidian = Color(0xFF070609)         // Primary app background
val SmokedCrimsonSlate = Color(0xFF120E14)    // Cards, elevated surfaces, composer, sheets
val ElevatedCrimsonSlate = Color(0xFF1A141D)  // Higher-elevation surfaces / selected containers
val CrimsonBorderSubtle = Color(0xFF2D161D)   // Crisp 1.dp borders on cards and inputs

val RonovaCrimson = Color(0xFFC81D35)         // Primary accent, active buttons, selected highlights
val RonovaCrimsonMuted = Color(0xFF6E1423)    // Subtle tinted containers / pressed states
val HorizonFlare = Color(0xFFFF3B56)          // Sparse high-energy glow (active dot, flare, progress)

val PaleSilverIvory = Color(0xFFEAE4E6)       // Primary readable text
val MutedAsh = Color(0xFF8E848A)              // Secondary text, captions, placeholders

val GazeGold = Color(0xFFE5B84B)              // Reserved strictly for Thinking/Reasoning & active tier highlights

val StatusErrorCrimson = Color(0xFFFF5263)    // Error / destructive state
val StatusSuccessEmerald = Color(0xFF2ECC71)  // Muted, clean success state

// =============================================================================
// Backward-Compatible Aliases (Remapped cleanly to the Ronova Palette)
// Preserves source compatibility for screens pending Step 2 layout refactoring.
// =============================================================================
@Deprecated(
    message = "Use RonovaCrimsonMuted instead.",
    replaceWith = ReplaceWith("RonovaCrimsonMuted")
)
val RonovaDeepPurple = RonovaCrimsonMuted

@Deprecated(
    message = "Use RonovaCrimson instead.",
    replaceWith = ReplaceWith("RonovaCrimson")
)
val RonovaPurple = RonovaCrimson

@Deprecated(
    message = "Use HorizonFlare instead.",
    replaceWith = ReplaceWith("HorizonFlare")
)
val RonovaPurpleLight = HorizonFlare

@Deprecated(
    message = "Use HorizonFlare instead.",
    replaceWith = ReplaceWith("HorizonFlare")
)
val RonovaRed = HorizonFlare

@Deprecated(
    message = "Use HorizonFlare instead.",
    replaceWith = ReplaceWith("HorizonFlare")
)
val RonovaGlow = HorizonFlare

// Model Category Accents (aligned strictly to Ronova tokens)
val CategoryFlash = GazeGold                  // ⚡ Flash / high-speed highlight
val CategorySystem = RonovaCrimson            // 🧠 System / deep reasoning
val CategoryAstra = StatusSuccessEmerald      // ☄️ Astra / local & verified engine

// Dark-first Surface & Content Aliases
val DarkBackground = AbyssObsidian
val DarkSurface = SmokedCrimsonSlate
val DarkSurfaceVariant = ElevatedCrimsonSlate
val DarkSurfaceElevated = ElevatedCrimsonSlate
val DarkOutline = CrimsonBorderSubtle
val DarkOutlineSubtle = CrimsonBorderSubtle

val DarkOnBackground = PaleSilverIvory
val DarkOnSurface = PaleSilverIvory
val DarkOnSurfaceVariant = MutedAsh
val DarkOnSurfaceMuted = MutedAsh

// Light Theme Fallback Counterparts (crimson-ivory neutral)
val LightBackground = Color(0xFFFBF9FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF3ECEE)
val LightSurfaceElevated = Color(0xFFEBE1E4)
val LightOutline = Color(0xFFD5C5CA)
val LightOutlineSubtle = Color(0xFFE9DDE1)
val LightOnBackground = Color(0xFF140F12)
val LightOnSurface = Color(0xFF1B1418)
val LightOnSurfaceVariant = Color(0xFF63575D)
val LightOnSurfaceMuted = Color(0xFF8E848A)

// Shared Brand Gradients (Crimson & Obsidian Flare)
val RonovaBrandGradient = Brush.horizontalGradient(
    colors = listOf(RonovaCrimsonMuted, RonovaCrimson, HorizonFlare)
)

val RonovaVerticalGradient = Brush.verticalGradient(
    colors = listOf(HorizonFlare, RonovaCrimson, RonovaCrimsonMuted)
)

val RonovaOrbitalGradient = Brush.linearGradient(
    colors = listOf(RonovaCrimsonMuted, RonovaCrimson, HorizonFlare, GazeGold)
)
