package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// =============================================================================
// Official Ronova Palette (Matte Dark + Subtle Crimson Signature)
// =============================================================================
val AbyssObsidian = Color(0xFF0B0B0D)         // Primary matte dark background
val SmokedCrimsonSlate = Color(0xFF141417)    // Matte cards, drawer, composer, sheets
val ElevatedCrimsonSlate = Color(0xFF1C1C21)  // Elevated matte pills, inputs, active containers
val CrimsonBorderSubtle = Color(0xFF26262C)   // Muted gray 1.dp borders on cards and inputs

val MatteObsidian = AbyssObsidian
val MatteCard = SmokedCrimsonSlate
val MatteElevated = ElevatedCrimsonSlate
val MatteBorder = CrimsonBorderSubtle

val RonovaCrimson = Color(0xFFDC2626)         // Crisp crimson signature (selection/focus/press borders & accents)
val RonovaCrimsonMuted = Color(0xFF241618)    // Muted dark crimson tint for sparse error/subtle containers
val HorizonFlare = Color(0xFFEF4444)          // Clean crimson-red highlight icon/indicator tint

val PaleSilverIvory = Color(0xFFEAECEF)       // Primary readable text
val MutedAsh = Color(0xFF8E9099)              // Secondary text, captions, placeholders
val PerformanceMetricGray = Color(0xFF8A8A93) // Subtle muted gray for message timing/speed metrics

val GazeGold = Color(0xFFE5B84B)              // Reserved strictly for Thinking/Reasoning & pinned highlights

val StatusErrorCrimson = Color(0xFFEF4444)    // Error / destructive / disconnected state
val StatusWarningOrange = Color(0xFFF59E0B)   // Weak / high-latency / connecting state
val StatusSuccessEmerald = Color(0xFF2ECC71)  // Muted, clean strong connection state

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
