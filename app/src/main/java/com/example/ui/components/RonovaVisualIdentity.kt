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
import com.example.ui.theme.RonovaPalette
import com.example.ui.theme.ronovaPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sharp geometric crest inspired by Ronova's winged eye, dynamically tinted by [ronovaPalette].
 * Respects [RonovaPalette.glowAlpha] (zero glow in Pure Monochrome mode).
 */
@Composable
fun RonovaEmblem(
    modifier: Modifier = Modifier,
    animated: Boolean = false
) {
    val palette = ronovaPalette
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

        val flareAlpha = (0.22f + pulse * 0.20f) * palette.glowAlpha
        val auraRadius = r * (0.90f + pulse * 0.12f)

        // 1. Subtle radial aura behind the crest (omitted when glowAlpha == 0f)
        if (flareAlpha > 0f) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.accentFlare.copy(alpha = flareAlpha),
                        palette.accent.copy(alpha = flareAlpha * 0.55f),
                        palette.accentMuted.copy(alpha = flareAlpha * 0.22f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = auraRadius
                ),
                radius = auraRadius,
                center = Offset(cx, cy)
            )
        }

        // 2. Subtle crest halo ring behind wings
        drawCircle(
            color = palette.borderSubtle.copy(alpha = 0.85f),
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
                colors = listOf(palette.textPrimary, palette.accent),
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
                colors = listOf(palette.accentFlare, palette.accentMuted),
                startY = cy + r * 0.32f,
                endY = cy + r * 0.76f
            )
        )

        // 4. Twin symmetrical sharp wings
        drawWingPair(cx = cx, cy = cy, r = r, flareAlpha = flareAlpha, palette = palette)

        // 5. Central eye crest
        val eyeHalfW = r * 0.33f
        val eyeHalfH = r * 0.18f
        val eyePath = Path().apply {
            moveTo(cx - eyeHalfW, cy)
            quadraticTo(cx, cy - eyeHalfH * 1.45f, cx + eyeHalfW, cy)
            quadraticTo(cx, cy + eyeHalfH * 1.45f, cx - eyeHalfW, cy)
            close()
        }
        drawPath(path = eyePath, color = palette.background)
        drawPath(
            path = eyePath,
            color = palette.textPrimary.copy(alpha = 0.88f),
            style = Stroke(
                width = (r * 0.036f).coerceAtLeast(1.2f),
                join = StrokeJoin.Round
            )
        )

        // Iris fill
        val irisRadius = r * 0.135f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.accentFlare,
                    palette.accent,
                    palette.accentMuted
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
        drawPath(path = slitPath, color = palette.background)

        // Specular highlight
        drawCircle(
            color = palette.textPrimary.copy(alpha = 0.90f),
            radius = (irisRadius * 0.18f).coerceAtLeast(1.2f),
            center = Offset(cx - irisRadius * 0.22f, cy - irisRadius * 0.22f)
        )
    }
}

private fun DrawScope.drawWingPair(
    cx: Float,
    cy: Float,
    r: Float,
    flareAlpha: Float,
    palette: RonovaPalette
) {
    val edgeStroke = Stroke(
        width = (r * 0.022f).coerceAtLeast(0.8f),
        cap = StrokeCap.Round,
        join = StrokeJoin.Miter
    )

    for (side in listOf(-1f, 1f)) {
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
                colors = listOf(
                    palette.accentMuted,
                    palette.accent,
                    palette.accentFlare.copy(alpha = (0.85f + flareAlpha * 0.3f).coerceAtMost(1f))
                ),
                start = Offset(cx + side * r * 0.22f, cy),
                end = Offset(cx + side * r * 0.88f, cy - r * 0.44f)
            )
        )
        drawPath(
            path = upperWing,
            color = palette.textPrimary.copy(alpha = 0.65f),
            style = edgeStroke
        )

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
                colors = listOf(palette.accent, palette.accentMuted),
                start = Offset(cx + side * r * 0.24f, cy),
                end = Offset(cx + side * r * 0.82f, cy)
            )
        )
        drawPath(
            path = midWing,
            color = palette.textPrimary.copy(alpha = 0.48f),
            style = edgeStroke
        )

        val lowerWing = Path().apply {
            moveTo(cx + side * r * 0.18f, cy + r * 0.14f)
            lineTo(cx + side * r * 0.62f, cy + r * 0.28f)
            lineTo(cx + side * r * 0.36f, cy + r * 0.46f)
            lineTo(cx + side * r * 0.14f, cy + r * 0.26f)
            close()
        }
        drawPath(
            path = lowerWing,
            color = palette.accentMuted.copy(alpha = 0.92f)
        )
        drawPath(
            path = lowerWing,
            color = palette.textPrimary.copy(alpha = 0.45f),
            style = edgeStroke
        )
    }
}

/**
 * Atmospheric celestial backdrop rendered with pure Compose [Canvas].
 */
@Composable
fun RonovaCrimsonEyeBackdrop(
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        drawRect(color = palette.background)

        if (!palette.glowEnabled) return@Canvas

        val eyeCenter = Offset(w * 0.5f, h * 0.25f)
        val auraRadius = maxOf(w, h) * 0.62f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.accentFlare.copy(alpha = 0.14f * palette.glowAlpha),
                    palette.accent.copy(alpha = 0.08f * palette.glowAlpha),
                    palette.accentMuted.copy(alpha = 0.04f * palette.glowAlpha),
                    Color.Transparent
                ),
                center = eyeCenter,
                radius = auraRadius
            ),
            radius = auraRadius,
            center = eyeCenter
        )

        val ringStroke = Stroke(width = 1.dp.toPx())
        val baseRingRadius = w * 0.26f
        for (multiplier in listOf(0.85f, 1.18f, 1.55f)) {
            drawCircle(
                color = palette.accent.copy(alpha = 0.08f),
                radius = baseRingRadius * multiplier,
                center = eyeCenter,
                style = ringStroke
            )
        }

        val rayCount = 12
        for (i in 0 until rayCount) {
            val angle = (i.toFloat() / rayCount) * (2f * PI.toFloat())
            val innerR = baseRingRadius * 0.55f
            val outerR = baseRingRadius * 1.75f
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(
                        palette.accentFlare.copy(alpha = 0.09f),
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

        val eyeWidth = w * 0.58f
        val eyeHeight = w * 0.14f
        drawCelestialEyeMotif(
            center = eyeCenter,
            halfWidth = eyeWidth * 0.5f,
            halfHeight = eyeHeight * 0.5f,
            contourAlpha = 0.22f,
            irisAlpha = 0.26f,
            palette = palette
        )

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
                irisAlpha = 0.18f,
                palette = palette
            )
        }
    }
}

private fun DrawScope.drawCelestialEyeMotif(
    center: Offset,
    halfWidth: Float,
    halfHeight: Float,
    contourAlpha: Float,
    irisAlpha: Float,
    palette: RonovaPalette
) {
    val outerContour = Path().apply {
        moveTo(center.x - halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        quadraticTo(center.x, center.y - halfHeight * 1.55f, center.x + halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        quadraticTo(center.x, center.y + halfHeight * 1.35f, center.x - halfWidth * 1.25f, center.y - halfHeight * 0.15f)
        close()
    }
    drawPath(
        path = outerContour,
        color = palette.accentMuted.copy(alpha = contourAlpha * 0.45f)
    )
    drawPath(
        path = outerContour,
        color = palette.accent.copy(alpha = contourAlpha),
        style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round)
    )

    val irisR = halfHeight * 0.68f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                palette.accentFlare.copy(alpha = irisAlpha),
                palette.accent.copy(alpha = irisAlpha * 0.65f),
                Color.Transparent
            ),
            center = center,
            radius = irisR * 1.35f
        ),
        radius = irisR * 1.35f,
        center = center
    )

    val pupilPath = Path().apply {
        moveTo(center.x, center.y - irisR * 0.7f)
        lineTo(center.x + irisR * 0.20f, center.y)
        lineTo(center.x, center.y + irisR * 0.7f)
        lineTo(center.x - irisR * 0.20f, center.y)
        close()
    }
    drawPath(path = pupilPath, color = palette.background.copy(alpha = 0.75f))
}

/**
 * Razor-thin horizontal horizon slash with centered 4-point diamond flare.
 * Respects [RonovaPalette.glowEnabled] so Pure Monochrome renders a clean silver hairline without glow.
 */
@Composable
fun RonovaHorizonDivider(
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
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
            0.22f to palette.accentMuted.copy(alpha = 0.45f),
            0.42f to palette.accent.copy(alpha = 0.85f),
            0.50f to palette.accentFlare,
            0.58f to palette.accent.copy(alpha = 0.85f),
            0.78f to palette.accentMuted.copy(alpha = 0.45f),
            1.0f to Color.Transparent
        )

        if (palette.glowEnabled) {
            drawLine(
                brush = horizonBrush,
                start = Offset(0f, cy),
                end = Offset(w, cy),
                strokeWidth = 3.5.dp.toPx(),
                alpha = 0.28f * palette.glowAlpha
            )
        }

        drawLine(
            brush = horizonBrush,
            start = Offset(0f, cy),
            end = Offset(w, cy),
            strokeWidth = 1.dp.toPx()
        )

        if (palette.glowEnabled) {
            val flareHaloRadius = (h * 0.55f).coerceAtLeast(6.dp.toPx())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.accentFlare.copy(alpha = 0.65f * palette.glowAlpha),
                        palette.accent.copy(alpha = 0.25f * palette.glowAlpha),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = flareHaloRadius
                ),
                radius = flareHaloRadius,
                center = Offset(cx, cy)
            )
        }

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
        drawPath(path = starPath, color = palette.textPrimary)
    }
}
