package com.example.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.example.domain.overlay.ChibiSpriteRegistry
import com.example.domain.overlay.CompanionState
import com.example.domain.overlay.FloatingOverlayMode
import kotlin.math.sin

/**
 * Custom floating assistant view rendering either the glowing Crimson Orb or the modular
 * Chibi Companion (backed by [CompanionState] and [ChibiSpriteRegistry] drawable/mouth/hand slots).
 * Runs animation frames ONLY while active ([THINKING], [SPEAKING], [ACTION], [SUCCESS]) to keep
 * idle RAM and battery usage near zero.
 */
class CompanionOrbView(context: Context) : View(context) {

    var overlayMode: FloatingOverlayMode = FloatingOverlayMode.CRIMSON_ORB
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var companionState: CompanionState = CompanionState.IDLE
        set(value) {
            if (field != value) {
                field = value
                syncAnimatorState()
                invalidate()
            }
        }

    var isDockedLeft: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isAgentRunning: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                syncAnimatorState()
                invalidate()
            }
        }

    private var animPhase = 0f
    private var animator: ValueAnimator? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.2f)
    }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokeDetailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(2.0f)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(11f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val drawRect = RectF()

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun shouldAnimate(): Boolean {
        if (!isAttachedToWindow || alpha < 0.4f) return false
        return isAgentRunning || companionState == CompanionState.THINKING ||
            companionState == CompanionState.SPEAKING ||
            companionState == CompanionState.ACTION ||
            companionState == CompanionState.SUCCESS ||
            companionState == CompanionState.PLAYFUL
    }

    fun syncAnimatorState() {
        if (shouldAnimate()) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                    duration = 1400L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        animPhase = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            animator?.cancel()
            animator = null
            animPhase = 0f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimatorState()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun setAlpha(alpha: Float) {
        super.setAlpha(alpha)
        syncAnimatorState()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val slot = ChibiSpriteRegistry.slotFor(companionState)
        val accentColor = if (isAgentRunning) 0xFFDC2626.toInt() else slot.accentTintArgb

        if (companionState == CompanionState.EDGE_PERCH) {
            drawEdgePerchTab(canvas, w, h, accentColor)
            return
        }

        val cx = w * 0.5f
        val cy = h * 0.5f
        val baseRadius = (minOf(w, h) * 0.36f)
        val pulseOffset = if (animator != null) sin(animPhase.toDouble()).toFloat() * dp(1.8f) else 0f

        // Outer crimson halo
        val glowRadius = baseRadius + dp(8f) + pulseOffset
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            glowRadius.coerceAtLeast(8f),
            intArrayOf(
                withAlpha(accentColor, (slot.haloAlpha * 0.55f).coerceIn(0f, 1f)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        // Obsidian sphere base
        bodyPaint.color = 0xFF0E0E12.toInt()
        canvas.drawCircle(cx, cy, baseRadius, bodyPaint)

        rimPaint.color = accentColor
        canvas.drawCircle(cx, cy, baseRadius - dp(1f), rimPaint)

        if (overlayMode == FloatingOverlayMode.CHIBI_COMPANION) {
            drawChibiCompanion(canvas, cx, cy, baseRadius, slot, accentColor)
        } else {
            drawCrimsonOrbCore(canvas, cx, cy, baseRadius, accentColor, slot.badgeText)
        }
    }

    private fun drawEdgePerchTab(canvas: Canvas, w: Float, h: Float, accentColor: Int) {
        val tabW = w * 0.54f
        val tabTop = h * 0.14f
        val tabBottom = h * 0.86f
        if (isDockedLeft) {
            drawRect.set(-dp(8f), tabTop, tabW, tabBottom)
        } else {
            drawRect.set(w - tabW, tabTop, w + dp(8f), tabBottom)
        }
        bodyPaint.color = 0xFF141418.toInt()
        canvas.drawRoundRect(drawRect, dp(14f), dp(14f), bodyPaint)
        rimPaint.color = accentColor
        canvas.drawRoundRect(drawRect, dp(14f), dp(14f), rimPaint)

        val gripX = if (isDockedLeft) tabW - dp(8f) else (w - tabW + dp(8f))
        detailPaint.color = accentColor
        canvas.drawCircle(gripX, h * 0.5f, dp(3.5f), detailPaint)
    }

    private fun drawCrimsonOrbCore(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        accentColor: Int,
        badgeText: String?
    ) {
        val innerR = radius * 0.68f
        bodyPaint.shader = RadialGradient(
            cx - innerR * 0.25f,
            cy - innerR * 0.25f,
            innerR.coerceAtLeast(4f),
            intArrayOf(
                0xFFFF4D6D.toInt(),
                accentColor,
                0xFF4A0614.toInt()
            ),
            floatArrayOf(0.0f, 0.55f, 1.0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, innerR, bodyPaint)
        bodyPaint.shader = null

        val label = if (isAgentRunning) "⚡" else badgeText
        if (!label.isNullOrBlank()) {
            val fm = badgeTextPaint.fontMetrics
            val textY = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(label, cx, textY, badgeTextPaint)
        }
    }

    private fun drawChibiCompanion(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        slot: com.example.domain.overlay.ChibiStateSlot,
        accentColor: Int
    ) {
        // Custom plugged drawable slot support
        val customBaseRes = slot.baseDrawableRes
        if (customBaseRes != null) {
            val drawable = runCatching { ContextCompat.getDrawable(context, customBaseRes) }.getOrNull()
            if (drawable != null) {
                val inset = (radius * 0.16f).toInt()
                drawable.setBounds(
                    (cx - radius + inset).toInt(),
                    (cy - radius + inset).toInt(),
                    (cx + radius - inset).toInt(),
                    (cy + radius - inset).toInt()
                )
                drawable.draw(canvas)

                if (companionState == CompanionState.SPEAKING && slot.mouthFrames.isNotEmpty()) {
                    val idx = ((animPhase / (Math.PI * 2.0)) * slot.mouthFrames.size).toInt()
                        .coerceIn(0, slot.mouthFrames.lastIndex)
                    val mouthDrawable = runCatching {
                        ContextCompat.getDrawable(context, slot.mouthFrames[idx])
                    }.getOrNull()
                    mouthDrawable?.apply {
                        setBounds(
                            (cx - radius * 0.25f).toInt(),
                            (cy + radius * 0.12f).toInt(),
                            (cx + radius * 0.25f).toInt(),
                            (cy + radius * 0.42f).toInt()
                        )
                        draw(canvas)
                    }
                }
                if (companionState == CompanionState.SPEAKING && slot.handFrames.isNotEmpty()) {
                    val idx = ((animPhase / (Math.PI * 2.0)) * slot.handFrames.size).toInt()
                        .coerceIn(0, slot.handFrames.lastIndex)
                    val handDrawable = runCatching {
                        ContextCompat.getDrawable(context, slot.handFrames[idx])
                    }.getOrNull()
                    handDrawable?.apply {
                        setBounds(
                            (cx + radius * 0.3f).toInt(),
                            (cy + radius * 0.05f).toInt(),
                            (cx + radius * 0.78f).toInt(),
                            (cy + radius * 0.55f).toInt()
                        )
                        draw(canvas)
                    }
                }
                return
            }
        }

        // Vector chibi face silhouette inside the obsidian orb until custom PNG slots are plugged
        detailPaint.color = 0xFF1A1A22.toInt()
        canvas.drawCircle(cx, cy, radius * 0.78f, detailPaint)

        // Small crimson hair/ear crest accents
        detailPaint.color = accentColor
        canvas.drawCircle(cx - radius * 0.48f, cy - radius * 0.48f, radius * 0.19f, detailPaint)
        canvas.drawCircle(cx + radius * 0.48f, cy - radius * 0.48f, radius * 0.19f, detailPaint)

        // Expressive eyes by CompanionState
        detailPaint.color = Color.WHITE
        val eyeOffsetX = radius * 0.28f
        val eyeY = cy - radius * 0.08f
        when (companionState) {
            CompanionState.SUCCESS -> {
                strokeDetailPaint.color = accentColor
                canvas.drawArc(
                    cx - eyeOffsetX - dp(4f), eyeY - dp(3f),
                    cx - eyeOffsetX + dp(4f), eyeY + dp(4f),
                    180f, 180f, false, strokeDetailPaint
                )
                canvas.drawArc(
                    cx + eyeOffsetX - dp(4f), eyeY - dp(3f),
                    cx + eyeOffsetX + dp(4f), eyeY + dp(4f),
                    180f, 180f, false, strokeDetailPaint
                )
            }
            CompanionState.PLAYFUL -> {
                canvas.drawCircle(cx - eyeOffsetX, eyeY, dp(3.0f), detailPaint)
                strokeDetailPaint.color = Color.WHITE
                canvas.drawLine(cx + eyeOffsetX - dp(3.5f), eyeY, cx + eyeOffsetX + dp(3.5f), eyeY, strokeDetailPaint)
            }
            else -> {
                canvas.drawCircle(cx - eyeOffsetX, eyeY, dp(3.1f), detailPaint)
                canvas.drawCircle(cx + eyeOffsetX, eyeY, dp(3.1f), detailPaint)
                detailPaint.color = accentColor
                canvas.drawCircle(cx - eyeOffsetX, eyeY, dp(1.5f), detailPaint)
                canvas.drawCircle(cx + eyeOffsetX, eyeY, dp(1.5f), detailPaint)
            }
        }

        // Mouth animation for SPEAKING vs THINKING vs IDLE
        strokeDetailPaint.color = accentColor
        val mouthY = cy + radius * 0.28f
        when (companionState) {
            CompanionState.SPEAKING -> {
                val openH = (dp(1.5f) + kotlin.math.abs(sin(animPhase * 2.0)).toFloat() * dp(4.5f))
                detailPaint.color = accentColor
                drawRect.set(cx - dp(4.2f), mouthY - openH * 0.5f, cx + dp(4.2f), mouthY + openH * 0.5f)
                canvas.drawOval(drawRect, detailPaint)
            }
            CompanionState.THINKING -> {
                detailPaint.color = accentColor
                canvas.drawCircle(cx - dp(5f), mouthY, dp(1.6f), detailPaint)
                canvas.drawCircle(cx, mouthY, dp(1.6f), detailPaint)
                canvas.drawCircle(cx + dp(5f), mouthY, dp(1.6f), detailPaint)
            }
            else -> {
                canvas.drawArc(
                    cx - dp(5f), mouthY - dp(3f),
                    cx + dp(5f), mouthY + dp(4f),
                    20f, 140f, false, strokeDetailPaint
                )
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
