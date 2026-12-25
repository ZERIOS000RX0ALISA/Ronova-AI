package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom Ronova Crimson Eye & Orbiting Flare loading indicator.
 * Animated with a continuous orbital crimson flare sweep around a sleek crimson eye core,
 * incorporating a subtle [GazeGold] shimmer when reasoning/thinking is active.
 */
@Composable
fun RonovaLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    strokeWidth: Dp = (size.value * 0.1f).coerceIn(2.5f, 6f).dp,
    trackAlpha: Float = 0.22f,
    isReasoning: Boolean = false
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ronova_crimson_eye_loading")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing)
        ),
        label = "orbit_angle"
    )
    val irisPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "iris_pulse"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val ringRadius = (minOf(w, h) / 2f) - strokePx * 1.15f
            if (ringRadius <= 0f) return@Canvas

            val arcTopLeft = Offset(cx - ringRadius, cy - ringRadius)
            val arcSize = Size(ringRadius * 2f, ringRadius * 2f)

            // 1. Subtle outer orbital track
            drawCircle(
                color = RonovaCrimsonMuted.copy(alpha = trackAlpha),
                radius = ringRadius,
                center = Offset(cx, cy),
                style = Stroke(width = strokePx)
            )

            // 2. Orbiting crimson flare sweep (+ GazeGold shimmer when reasoning is active)
            val sweepAngle = 150f
            val flareHighlight = if (isReasoning) GazeGold else HorizonFlare
            rotate(degrees = orbitAngle, pivot = Offset(cx, cy)) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0.0f to Color.Transparent,
                        0.15f to RonovaCrimsonMuted.copy(alpha = 0.45f),
                        0.32f to RonovaCrimson,
                        0.40f to flareHighlight,
                        0.44f to Color.Transparent,
                        center = Offset(cx, cy)
                    ),
                    startAngle = 0f,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx * 1.1f, cap = StrokeCap.Round)
                )
            }

            // 3. Bright leading energy bead at the tip of the orbiting flare
            val headRadians = ((orbitAngle + sweepAngle) * PI / 180.0).toFloat()
            val beadCenter = Offset(
                x = cx + ringRadius * cos(headRadians),
                y = cy + ringRadius * sin(headRadians)
            )
            drawCircle(
                color = flareHighlight.copy(alpha = 0.48f),
                radius = strokePx * 1.35f,
                center = beadCenter
            )
            drawCircle(
                color = PaleSilverIvory,
                radius = strokePx * 0.65f,
                center = beadCenter
            )

            // 4. Inner Ronova Crimson Eye motif
            val eyeHalfW = ringRadius * 0.62f
            val eyeHalfH = ringRadius * 0.34f
            val eyePath = Path().apply {
                moveTo(cx - eyeHalfW, cy)
                quadraticTo(cx, cy - eyeHalfH * 1.38f, cx + eyeHalfW, cy)
                quadraticTo(cx, cy + eyeHalfH * 1.38f, cx - eyeHalfW, cy)
                close()
            }
            drawPath(path = eyePath, color = AbyssObsidian)
            drawPath(
                path = eyePath,
                color = if (isReasoning) {
                    GazeGold.copy(alpha = 0.65f + irisPulse * 0.25f)
                } else {
                    RonovaCrimson.copy(alpha = 0.85f)
                },
                style = Stroke(
                    width = (strokePx * 0.65f).coerceAtLeast(1.1f),
                    join = StrokeJoin.Round
                )
            )

            val irisRadius = eyeHalfH * (0.72f + irisPulse * 0.14f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = if (isReasoning) {
                        listOf(GazeGold.copy(alpha = 0.92f), HorizonFlare, RonovaCrimson)
                    } else {
                        listOf(HorizonFlare, RonovaCrimson, RonovaCrimsonMuted)
                    },
                    center = Offset(cx, cy),
                    radius = irisRadius
                ),
                radius = irisRadius,
                center = Offset(cx, cy)
            )

            // Vertical slit pupil
            val pupilPath = Path().apply {
                moveTo(cx, cy - irisRadius * 0.72f)
                lineTo(cx + irisRadius * 0.24f, cy)
                lineTo(cx, cy + irisRadius * 0.72f)
                lineTo(cx - irisRadius * 0.24f, cy)
                close()
            }
            drawPath(path = pupilPath, color = AbyssObsidian)
        }
    }
}
