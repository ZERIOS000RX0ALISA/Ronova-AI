package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusSuccessEmerald
import kotlin.math.cos
import kotlin.math.sin

data class RonovaAvatarPreset(
    val index: Int,
    val label: String,
    val primaryColor: Color,
    val secondaryColor: Color
)

val RONOVA_PRESET_AVATARS: List<RonovaAvatarPreset> = listOf(
    RonovaAvatarPreset(0, "Crimson Core", RonovaCrimson, HorizonFlare),
    RonovaAvatarPreset(1, "Cyber Ronin", HorizonFlare, PaleSilverIvory),
    RonovaAvatarPreset(2, "Sovereign Crest", GazeGold, RonovaCrimson),
    RonovaAvatarPreset(3, "Astra Orbit", StatusSuccessEmerald, HorizonFlare),
    RonovaAvatarPreset(4, "Obsidian Kitsune", RonovaCrimson, GazeGold),
    RonovaAvatarPreset(5, "Neural Pulse", PaleSilverIvory, RonovaCrimson)
)

@Composable
fun RonovaPresetAvatar(
    avatarIndex: Int,
    size: Dp = 44.dp,
    showSelectionRing: Boolean = false,
    showEditBadge: Boolean = false,
    modifier: Modifier = Modifier
) {
    val safeIndex = ((avatarIndex % RONOVA_PRESET_AVATARS.size) + RONOVA_PRESET_AVATARS.size) % RONOVA_PRESET_AVATARS.size
    val preset = RONOVA_PRESET_AVATARS[safeIndex]

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            preset.primaryColor.copy(alpha = 0.34f),
                            SmokedCrimsonSlate,
                            AbyssObsidian
                        )
                    )
                )
                .border(
                    width = if (showSelectionRing) 2.dp else 1.dp,
                    color = if (showSelectionRing) preset.secondaryColor else CrimsonBorderSubtle,
                    shape = CircleShape
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = this.size.width
                val h = this.size.height
                val cx = w / 2f
                val cy = h / 2f
                val r = minOf(w, h) * 0.48f

                // Outer subtle orbital ring
                drawCircle(
                    color = preset.primaryColor.copy(alpha = 0.35f),
                    radius = r * 0.86f,
                    center = Offset(cx, cy),
                    style = Stroke(width = w * 0.03f)
                )

                when (safeIndex) {
                    0 -> {
                        // Crimson Core: winged diamond reticle + iris core
                        val diamond = Path().apply {
                            moveTo(cx, cy - r * 0.56f)
                            lineTo(cx + r * 0.58f, cy)
                            lineTo(cx, cy + r * 0.56f)
                            lineTo(cx - r * 0.58f, cy)
                            close()
                        }
                        drawPath(
                            path = diamond,
                            color = preset.primaryColor.copy(alpha = 0.45f)
                        )
                        drawPath(
                            path = diamond,
                            color = preset.secondaryColor,
                            style = Stroke(width = w * 0.04f, cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = PaleSilverIvory,
                            radius = r * 0.16f,
                            center = Offset(cx, cy)
                        )
                    }
                    1 -> {
                        // Cyber Ronin: sharp visor + cyber helmet silhouette
                        val hood = Path().apply {
                            moveTo(cx, cy - r * 0.62f)
                            lineTo(cx + r * 0.54f, cy - r * 0.05f)
                            lineTo(cx + r * 0.38f, cy + r * 0.56f)
                            lineTo(cx - r * 0.38f, cy + r * 0.56f)
                            lineTo(cx - r * 0.54f, cy - r * 0.05f)
                            close()
                        }
                        drawPath(path = hood, color = RonovaCrimsonMuted.copy(alpha = 0.65f))
                        drawPath(
                            path = hood,
                            color = PaleSilverIvory.copy(alpha = 0.78f),
                            style = Stroke(width = w * 0.035f)
                        )
                        // Glowing visor slit
                        drawLine(
                            color = HorizonFlare,
                            start = Offset(cx - r * 0.36f, cy - r * 0.04f),
                            end = Offset(cx + r * 0.36f, cy - r * 0.04f),
                            strokeWidth = w * 0.09f,
                            cap = StrokeCap.Round
                        )
                    }
                    2 -> {
                        // Sovereign Crest: three-peak gold crown & ruby core
                        val crown = Path().apply {
                            moveTo(cx - r * 0.52f, cy + r * 0.34f)
                            lineTo(cx - r * 0.56f, cy - r * 0.24f)
                            lineTo(cx - r * 0.22f, cy + r * 0.04f)
                            lineTo(cx, cy - r * 0.48f)
                            lineTo(cx + r * 0.22f, cy + r * 0.04f)
                            lineTo(cx + r * 0.56f, cy - r * 0.24f)
                            lineTo(cx + r * 0.52f, cy + r * 0.34f)
                            close()
                        }
                        drawPath(path = crown, color = GazeGold.copy(alpha = 0.28f))
                        drawPath(
                            path = crown,
                            color = GazeGold,
                            style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = RonovaCrimson,
                            radius = r * 0.14f,
                            center = Offset(cx, cy + r * 0.16f)
                        )
                    }
                    3 -> {
                        // Astra Orbit: tilted planetary rings & emerald star
                        drawArc(
                            color = StatusSuccessEmerald,
                            startAngle = -20f,
                            sweepAngle = 220f,
                            useCenter = false,
                            topLeft = Offset(cx - r * 0.65f, cy - r * 0.24f),
                            size = Size(r * 1.3f, r * 0.48f),
                            style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
                        )
                        drawCircle(
                            color = HorizonFlare.copy(alpha = 0.85f),
                            radius = r * 0.26f,
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = PaleSilverIvory,
                            radius = r * 0.10f,
                            center = Offset(cx - r * 0.07f, cy - r * 0.07f)
                        )
                    }
                    4 -> {
                        // Obsidian Kitsune: angular fox mask + crimson markings
                        val mask = Path().apply {
                            moveTo(cx - r * 0.46f, cy - r * 0.54f)
                            lineTo(cx - r * 0.18f, cy - r * 0.18f)
                            lineTo(cx + r * 0.18f, cy - r * 0.18f)
                            lineTo(cx + r * 0.46f, cy - r * 0.54f)
                            lineTo(cx + r * 0.48f, cy + r * 0.06f)
                            lineTo(cx, cy + r * 0.56f)
                            lineTo(cx - r * 0.48f, cy + r * 0.06f)
                            close()
                        }
                        drawPath(path = mask, color = ElevatedSlateFill)
                        drawPath(
                            path = mask,
                            color = GazeGold.copy(alpha = 0.88f),
                            style = Stroke(width = w * 0.038f)
                        )
                        drawLine(
                            color = RonovaCrimson,
                            start = Offset(cx - r * 0.26f, cy + r * 0.02f),
                            end = Offset(cx - r * 0.08f, cy + r * 0.12f),
                            strokeWidth = w * 0.06f,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = RonovaCrimson,
                            start = Offset(cx + r * 0.26f, cy + r * 0.02f),
                            end = Offset(cx + r * 0.08f, cy + r * 0.12f),
                            strokeWidth = w * 0.06f,
                            cap = StrokeCap.Round
                        )
                    }
                    else -> {
                        // Neural Pulse: hexagonal node + waveform
                        val hex = Path().apply {
                            for (i in 0 until 6) {
                                val angle = Math.toRadians((60 * i - 30).toDouble())
                                val px = cx + (r * 0.56f * cos(angle)).toFloat()
                                val py = cy + (r * 0.56f * sin(angle)).toFloat()
                                if (i == 0) moveTo(px, py) else lineTo(px, py)
                            }
                            close()
                        }
                        drawPath(
                            path = hex,
                            color = RonovaCrimson.copy(alpha = 0.25f)
                        )
                        drawPath(
                            path = hex,
                            color = PaleSilverIvory.copy(alpha = 0.85f),
                            style = Stroke(width = w * 0.038f)
                        )
                        val wave = Path().apply {
                            moveTo(cx - r * 0.42f, cy)
                            lineTo(cx - r * 0.20f, cy)
                            lineTo(cx - r * 0.08f, cy - r * 0.26f)
                            lineTo(cx + r * 0.08f, cy + r * 0.26f)
                            lineTo(cx + r * 0.20f, cy)
                            lineTo(cx + r * 0.42f, cy)
                        }
                        drawPath(
                            path = wave,
                            color = HorizonFlare,
                            style = Stroke(width = w * 0.055f, cap = StrokeCap.Round)
                        )
                    }
                }
            }
        }

        if (showEditBadge) {
            val badgeSize = (size * 0.34f).coerceAtLeast(18.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .size(badgeSize)
                    .clip(CircleShape)
                    .background(RonovaCrimson)
                    .border(1.5.dp, AbyssObsidian, CircleShape)
                    .padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoCamera,
                    contentDescription = "Selected Avatar",
                    tint = Color.White,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private val ElevatedSlateFill = Color(0xFF231820)
