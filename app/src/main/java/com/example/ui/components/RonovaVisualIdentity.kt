package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sharp geometric crimson-and-silver crest inspired by Ronova's winged crimson eye.
 * Pure Compose [Canvas] drawing with zero bitmap overhead.
 *
 * @param animated Enables a subtle, slow breathing pulse on the inner horizon-flare aura.
 */
@Composable
fun RonovaEmblem(
    modifier: Modifier = Modifier,
    animated: Boolean = false
) {
    val pulse = if (animated) {
        val infiniteTransition = rememberInfiniteTransition(label = "ronova_emblem_pulse")
        val value by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "emblem_breath"
        )
        value
    } else {
        0.5f
    }

    Canvas(
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 64.dp)
    ) {
        val r = size.minDimension / 2f
        if (r <= 0f) return@Canvas
        val cx = size.width / 2f
        val cy = size.height / 2f

        val flareAlpha = 0.22f + pulse * 0.20f
        val auraRadius = r * (0.90f + pulse * 0.12f)

        // 1. Subtle radial crimson aura behind the crest
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    HorizonFlare.copy(alpha = flareAlpha),
                    RonovaCrimson.copy(alpha = flareAlpha * 0.55f),
                    RonovaCrimsonMuted.copy(alpha = flareAlpha * 0.22f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = auraRadius
            ),
            radius = auraRadius,
            center = Offset(cx, cy)
        )

        // 2. Subtle silver crest halo ring behind wings
        drawCircle(
            color = CrimsonBorderSubtle.copy(alpha = 0.85f),
            radius = r * 0.56f,
            center = Offset(cx, cy),
            style = Stroke(width = (r * 0.025f).coerceAtLeast(1f))
        )

        // 3. Upper crown spire & lower diamond pendant
        val topCrown = Path().apply {
            moveTo(cx, cy - r * 0.78f)
            lineTo(cx + r * 0.10f, cy - r * 0.48f)
            lineTo(cx, cy - r * 0.36f)
            lineTo(cx - r * 0.10f, cy - r * 0.48f)
            close()
        }
        drawPath(
            path = topCrown,
            brush = Brush.verticalGradient(
                colors = listOf(PaleSilverIvory, RonovaCrimson),
                startY = cy - r * 0.78f,
                endY = cy - r * 0.36f
            )
        )

        val lowerPendant = Path().apply {
            moveTo(cx, cy + r * 0.32f)
            lineTo(cx + r * 0.11f, cy + r * 0.52f)
            lineTo(cx, cy + r * 0.76f)
            lineTo(cx - r * 0.11f, cy + r * 0.52f)
            close()
        }
        drawPath(
            path = lowerPendant,
            brush = Brush.verticalGradient(
                colors = listOf(HorizonFlare, RonovaCrimsonMuted),
                startY = cy + r * 0.32f,
                endY = cy + r * 0.76f
            )
        )

        // 4. Twin symmetrical sharp crimson & silver wings
        drawWingPair(cx = cx, cy = cy, r = r, flareAlpha = flareAlpha)

        // 5. Central crimson-and-silver eye crest
        val eyeHalfW = r * 0.33f
        val eyeHalfH = r * 0.18f
        val eyePath = Path().apply {
            moveTo(cx - eyeHalfW, cy)
            quadraticTo(cx, cy - eyeHalfH * 1.45f, cx + eyeHalfW, cy)
            quadraticTo(cx, cy + eyeHalfH * 1.45f, cx - eyeHalfW, cy)
            close()
        }
        drawPath(path = eyePath, color = AbyssObsidian)
        drawPath(
            path = eyePath,
            color = PaleSilverIvory.copy(alpha = 0.88f),
            style = Stroke(
                width = (r * 0.036f).coerceAtLeast(1.2f),
                join = StrokeJoin.Round
            )
        )

        // Crimson iris glow
        val irisRadius = r * 0.135f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    HorizonFlare,
                    RonovaCrimson,
                    RonovaCrimsonMuted
                ),
                center = Offset(cx, cy),
                radius = irisRadius
            ),
            radius = irisRadius,
            center = Offset(cx, cy)
        )

        // Vertical diamond slit pupil
        val slitPath = Path().apply {
            moveTo(cx, cy - irisRadius * 0.78f)
            lineTo(cx + irisRadius * 0.24f, cy)
            lineTo(cx, cy + irisRadius * 0.78f)
            lineTo(cx - irisRadius * 0.24f, cy)
            close()
        }
        drawPath(path = slitPath, color = AbyssObsidian)

        // Specular highlight & inner flare core
        drawCircle(
            color = PaleSilverIvory.copy(alpha = 0.90f),
            radius = (irisRadius * 0.18f).coerceAtLeast(1.2f),
            center = Offset(cx - irisRadius * 0.22f, cy - irisRadius * 0.22f)
        )
    }
}

private fun DrawScope.drawWingPair(
    cx: Float,
    cy: Float,
    r: Float,
    flareAlpha: Float
) {
    val edgeStroke = Stroke(
        width = (r * 0.022f).coerceAtLeast(0.8f),
        cap = StrokeCap.Round,
        join = StrokeJoin.Miter
    )

    for (side in listOf(-1f, 1f)) {
        // Upper primary wing blade
        val upperWing = Path().apply {
            moveTo(cx + side * r * 0.22f, cy - r * 0.06f)
            lineTo(cx + side * r * 0.88f, cy - r * 0.44f)
            lineTo(cx + side * r * 0.66f, cy - r * 0.06f)
            lineTo(cx + side * r * 0.30f, cy + r * 0.04f)
            close()
        }
        drawPath(
            path = upperWing,
            brush = Brush.linearGradient(
                colors = listOf(RonovaCrimsonMuted, RonovaCrimson, HorizonFlare.copy(alpha = 0.85f + flareAlpha * 0.3f)),
                start = Offset(cx + side * r * 0.22f, cy),
                end = Offset(cx + side * r * 0.88f, cy - r * 0.44f)
            )
        )
        drawPath(
            path = upperWing,
            color = PaleSilverIvory.copy(alpha = 0.65f),
            style = edgeStroke
        )

        // Middle swept feather blade
        val midWing = Path().apply {
            moveTo(cx + side * r * 0.24f, cy + r * 0.02f)
            lineTo(cx + side * r * 0.82f, cy - r * 0.04f)
            lineTo(cx + side * r * 0.56f, cy + r * 0.20f)
            lineTo(cx + side * r * 0.22f, cy + r * 0.14f)
            close()
        }
        drawPath(
            path = midWing,
            brush = Brush.linearGradient(
                colors = listOf(RonovaCrimson, RonovaCrimsonMuted),
                start = Offset(cx + side * r * 0.24f, cy),
                end = Offset(cx + side * r * 0.82f, cy)
            )
        )
        drawPath(
            path = midWing,
            color = PaleSilverIvory.copy(alpha = 0.48f),
            style = edgeStroke
        )

        // Lower silver-tipped secondary winglet
        val lowerWing = Path().apply {
            moveTo(cx + side * r * 0.18f, cy + r * 0.14f)
            lineTo(cx + side * r * 0.62f, cy + r * 0.28f)
            lineTo(cx + side * r * 0.36f, cy + r * 0.46f)
            lineTo(cx + side * r * 0.14f, cy + r * 0.26f)
            close()
        }
        drawPath(
            path = lowerWing,
            color = RonovaCrimsonMuted.copy(alpha = 0.92f)
        )
        drawPath(
            path = lowerWing,
            color = PaleSilverIvory.copy(alpha = 0.45f),
            style = edgeStroke
        )
    }
}

/**
 * Atmospheric celestial crimson-eye backdrop rendered with pure Compose [Canvas].
 * Designed for empty chat / hero surfaces: keeps contrast restrained so foreground
 * typography, cards, and interactive controls remain completely legible.
 */
@Composable
fun RonovaCrimsonEyeBackdrop(
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Solid abyssal base
        drawRect(color = AbyssObsidian)

        val eyeCenter = Offset(w * 0.5f, h * 0.25f)
        val auraRadius = maxOf(w, h) * 0.62f

        // 1. Wide atmospheric crimson mist fading cleanly into AbyssObsidian
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    HorizonFlare.copy(alpha = 0.14f),
                    RonovaCrimson.copy(alpha = 0.08f),
                    RonovaCrimsonMuted.copy(alpha = 0.04f),
                    Color.Transparent
                ),
                center = eyeCenter,
                radius = auraRadius
            ),
            radius = auraRadius,
            center = eyeCenter
        )

        // 2. Subtle celestial concentric orbital geometry around the upper sky eye
        val ringStroke = Stroke(width = 1.dp.toPx())
        val baseRingRadius = w * 0.26f
        for (multiplier in listOf(0.85f, 1.18f, 1.55f)) {
            drawCircle(
                color = RonovaCrimson.copy(alpha = 0.08f),
                radius = baseRingRadius * multiplier,
                center = eyeCenter,
                style = ringStroke
            )
        }

        // Delicate radial celestial rays
        val rayCount = 12
        for (i in 0 until rayCount) {
            val angle = (i.toFloat() / rayCount) * (2f * PI.toFloat())
            val innerR = baseRingRadius * 0.55f
            val outerR = baseRingRadius * 1.75f
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(
                        HorizonFlare.copy(alpha = 0.09f),
                        Color.Transparent
                    ),
                    start = Offset(
                        eyeCenter.x + cos(angle) * innerR,
                        eyeCenter.y + sin(angle) * innerR
                    ),
                    end = Offset(
                        eyeCenter.x + cos(angle) * outerR,
                        eyeCenter.y + sin(angle) * outerR
                    )
                ),
                start = Offset(
                    eyeCenter.x + cos(angle) * innerR,
                    eyeCenter.y + sin(angle) * innerR
                ),
                end = Offset(
                    eyeCenter.x + cos(angle) * outerR,
                    eyeCenter.y + sin(angle) * outerR
                ),
                strokeWidth = 0.8.dp.toPx()
            )
        }

        // 3. Central stylized celestial crimson eye silhouette (low-contrast atmospheric layer)
        val eyeWidth = w * 0.58f
        val eyeHeight = w * 0.14f
        drawCelestialEyeMotif(
            center = eyeCenter,
            halfWidth = eyeWidth * 0.5f,
            halfHeight = eyeHeight * 0.5f,
            contourAlpha = 0.22f,
            irisAlpha = 0.26f
        )

        // 4. Smaller flanking side-eye motifs along the upper brow arc
        val flankingOffsets = listOf(
            Offset(-w * 0.25f, -w * 0.025f) to 0.28f,
            Offset(w * 0.25f, -w * 0.025f) to 0.28f,
            Offset(-w * 0.20f, w * 0.045f) to 0.20f,
            Offset(w * 0.20f, w * 0.045f) to 0.20f
        )
        flankingOffsets.forEach { (delta, scale) ->
            drawCelestialEyeMotif(
                center = eyeCenter + delta,
                halfWidth = (eyeWidth * 0.5f) * scale,
                halfHeight = (eyeHeight * 0.5f) * scale * 1.15f,
                contourAlpha = 0.15f,
                irisAlpha = 0.18f
            )
        }
    }
}

private fun DrawScope.drawCelestialEyeMotif(
    center: Offset,
    halfWidth: Float,
    halfHeight: Float,
    contourAlpha: Float,
    irisAlpha: Float
) {
    val outerContour = Path().apply {
        moveTo(center.x - halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        quadraticTo(center.x, center.y - halfHeight * 1.55f, center.x + halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        quadraticTo(center.x, center.y + halfHeight * 1.35f, center.x - halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        close()
    }
    drawPath(
        path = outerContour,
        color = RonovaCrimsonMuted.copy(alpha = contourAlpha * 0.45f)
    )
    drawPath(
        path = outerContour,
        color = RonovaCrimson.copy(alpha = contourAlpha),
        style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
    )

    val irisR = halfHeight * 0.68f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                HorizonFlare.copy(alpha = irisAlpha),
                RonovaCrimson.copy(alpha = irisAlpha * 0.65f),
                Color.Transparent
            ),
            center = center,
            radius = irisR * 1.35f
        ),
        radius = irisR * 1.35f,
        center = center
    )

    // Subtle slit pupil core
    val pupilPath = Path().apply {
        moveTo(center.x, center.y - irisR * 0.7f)
        lineTo(center.x + irisR * 0.20f, center.y)
        lineTo(center.x, center.y + irisR * 0.7f)
        lineTo(center.x - irisR * 0.20f, center.y)
        close()
    }
    drawPath(path = pupilPath, color = AbyssObsidian.copy(alpha = 0.75f))
}

/**
 * Razor-thin horizontal glowing crimson horizon slash with a centered 4-point diamond flare.
 * Pure Compose [Canvas] component ready for hero headers and section dividers.
 */
@Composable
fun RonovaHorizonDivider(
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier.defaultMinSize(minWidth = 80.dp, minHeight = 14.dp)
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val cy = h / 2f
        val cx = w / 2f

        val horizonBrush = Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.22f to RonovaCrimsonMuted.copy(alpha = 0.45f),
            0.42f to RonovaCrimson.copy(alpha = 0.85f),
            0.50f to HorizonFlare,
            0.58f to RonovaCrimson.copy(alpha = 0.85f),
            0.78f to RonovaCrimsonMuted.copy(alpha = 0.45f),
            1.0f to Color.Transparent
        )

        // Soft bloom band around the horizon line
        drawLine(
            brush = horizonBrush,
            start = Offset(0f, cy),
            end = Offset(w, cy),
            strokeWidth = 3.5.dp.toPx(),
            alpha = 0.28f
        )

        // Razor-thin 1.dp crimson horizon beam
        drawLine(
            brush = horizonBrush,
            start = Offset(0f, cy),
            end = Offset(w, cy),
            strokeWidth = 1.dp.toPx()
        )

        // Centered flare halo
        val flareHaloRadius = (h * 0.55f).coerceAtLeast(6.dp.toPx())
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    HorizonFlare.copy(alpha = 0.65f),
                    RonovaCrimson.copy(alpha = 0.25f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = flareHaloRadius
            ),
            radius = flareHaloRadius,
            center = Offset(cx, cy)
        )

        // Crisp 4-point centered diamond star flare
        val starW = (h * 0.42f).coerceIn(5.dp.toPx(), 10.dp.toPx())
        val starH = (h * 0.42f).coerceIn(5.dp.toPx(), 10.dp.toPx())
        val starInner = starW * 0.22f
        val starPath = Path().apply {
            moveTo(cx, cy - starH)
            lineTo(cx + starInner, cy - starInner)
            lineTo(cx + starW, cy)
            lineTo(cx + starInner, cy + starInner)
            lineTo(cx, cy + starH)
            lineTo(cx - starInner, cy + starInner)
            lineTo(cx - starW, cy)
            lineTo(cx - starInner, cy - starInner)
            close()
        }
        drawPath(path = starPath, color = PaleSilverIvory)
    }
}
