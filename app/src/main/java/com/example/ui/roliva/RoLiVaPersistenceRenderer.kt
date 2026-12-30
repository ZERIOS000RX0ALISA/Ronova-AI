package com.example.ui.roliva

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.example.domain.roliva.RoLiVaState
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Hardware-friendly persistence-trail renderer for RoLiVa Live Voice.
 * Maintains an offscreen ARGB_8888 persistence bitmap cleared ONLY on initial Ready setup,
 * fading every active frame via an `rgba(0, 0, 0, 0.05)` black veil and blending trails,
 * accretion arcs, and sparks with PorterDuff.Mode.ADD ("lighter").
 *
 * Pre-allocates all Paints, Shaders, Matrices, and Rects so draw frames allocate zero objects.
 */
internal class RoLiVaPersistenceRenderer {

    private var bufferBitmap: Bitmap? = null
    private var bufferCanvas: Canvas? = null
    private var bufferWidth: Int = 0
    private var bufferHeight: Int = 0
    private var bufferDensityScale: Float = 1f
    private var readyFrameCleared: Boolean = false

    private val addXfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)

    private val fadeVeilPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(13, 0, 0, 0) // ~rgba(0, 0, 0, 0.05) persistence trail veil
    }
    private val readyFadePaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(64, 0, 0, 0)
    }
    private val trailLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        xfermode = addXfermode
    }
    private val additiveFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = addXfermode
    }
    private val sourceOverFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sourceOverRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val shockwavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        xfermode = addXfermode
    }
    private val blitPaint = Paint().apply {
        isFilterBitmap = true
    }

    private val shaderMatrix = Matrix()
    private val srcRect = Rect()
    private val dstRect = RectF()

    // Unit-radius radial shaders scaled cleanly via shaderMatrix (0 allocations per frame)
    private val photonHaloShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(245, 255, 251, 235),
            Color.argb(175, 245, 158, 11),
            Color.argb(68, 220, 38, 38),
            Color.TRANSPARENT
        ),
        floatArrayOf(0.45f, 0.64f, 0.82f, 1f),
        Shader.TileMode.CLAMP
    )
    private val centerPivotGlowShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(220, 255, 247, 237),
            Color.argb(115, 245, 158, 11),
            Color.argb(45, 220, 38, 38),
            Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.35f, 0.7f, 1f),
        Shader.TileMode.CLAMP
    )
    private val centerVoidMaskShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(210, 0, 0, 0),
            Color.argb(110, 0, 0, 0),
            Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP
    )
    private val supernovaFlashShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(255, 255, 255, 255),
            Color.argb(230, 255, 247, 237),
            Color.argb(165, 220, 38, 38),
            Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.28f, 0.62f, 1f),
        Shader.TileMode.CLAMP
    )

    fun renderToNativeCanvas(
        targetCanvas: Canvas,
        targetWidth: Float,
        targetHeight: Float,
        density: Float,
        physics: RoLiVaPhysicsEngine,
        state: RoLiVaState
    ) {
        if (targetWidth < 2f || targetHeight < 2f) return
        val canvas = ensureBufferCanvas(targetWidth, targetHeight) ?: return
        val bw = bufferWidth.toFloat()
        val bh = bufferHeight.toFloat()
        val scale = density * bufferDensityScale
        val cx = bw * 0.5f
        val cy = bh * 0.5f
        val minDim = min(bw, bh)

        // 1. Frame Fade Veil (NO clearRect during active motion!)
        if (state == RoLiVaState.READY) {
            if (!readyFrameCleared) {
                canvas.drawColor(Color.BLACK)
                readyFrameCleared = true
            } else {
                canvas.drawRect(0f, 0f, bw, bh, readyFadePaint)
            }
        } else {
            readyFrameCleared = false
            canvas.drawRect(0f, 0f, bw, bh, fadeVeilPaint)
        }

        val orbitBlend = physics.orbitBlend
        val energy = physics.smoothedAudioEnergy

        // 2. State 1: Standby horizontal 90-deg micro-dot line + subtle center pivot glow
        if (state == RoLiVaState.READY && orbitBlend < 0.05f) {
            drawStandbyMicroDots(canvas, cx, cy, minDim, scale, physics)
        }

        // 3. State 2: 200 Double Pendulums luminous butterfly-chaos web (ADD / "lighter")
        if (state != RoLiVaState.READY && state != RoLiVaState.EXITING && orbitBlend < 0.88f) {
            drawPendulumChaosWeb(canvas, cx, cy, minDim, scale, physics, orbitBlend, energy)
        }

        // 4. State 3: Layered 3D-Tilted Accretion Disk in 3 Strict Depth Passes
        if (state != RoLiVaState.READY && orbitBlend > 0.02f && (state != RoLiVaState.EXITING || physics.exitPhase == 1)) {
            val diskAlphaScale = if (state == RoLiVaState.EXITING) 1f else orbitBlend
            drawDistantStars(canvas, cx, cy, minDim, scale, physics)

            // Pass 1: Back Disk (sin(angle) < 0) in ADD ("lighter")
            drawAccretionDiskPass(
                canvas = canvas,
                cx = cx,
                cy = cy,
                minDim = minDim,
                scale = scale,
                physics = physics,
                isFrontPass = false,
                alphaScale = diskAlphaScale,
                energy = energy
            )

            // Pass 2: Pitch-Black Event Horizon + White-Gold Photon Ring in SRC_OVER ("source-over")
            drawEventHorizonAndPhotonRing(
                canvas = canvas,
                cx = cx,
                cy = cy,
                minDim = minDim,
                scale = scale,
                horizonScale = physics.eventHorizonScale,
                energy = energy,
                isSpeaking = state == RoLiVaState.SPEAKING
            )

            // Pass 3: Front Disk (sin(angle) >= 0) in ADD ("lighter")
            drawAccretionDiskPass(
                canvas = canvas,
                cx = cx,
                cy = cy,
                minDim = minDim,
                scale = scale,
                physics = physics,
                isFrontPass = true,
                alphaScale = diskAlphaScale,
                energy = energy
            )
        }

        // 5. State 4: 3-Stage Supernova Exit (750ms)
        if (state == RoLiVaState.EXITING) {
            drawSupernovaExit(canvas, cx, cy, minDim, scale, physics)
        }

        // Blit persistence buffer to screen Canvas
        val bmp = bufferBitmap ?: return
        srcRect.set(0, 0, bufferWidth, bufferHeight)
        dstRect.set(0f, 0f, targetWidth, targetHeight)
        targetCanvas.drawBitmap(bmp, srcRect, dstRect, blitPaint)
    }

    private fun drawStandbyMicroDots(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        physics: RoLiVaPhysicsEngine
    ) {
        // Subtle center pivot glow
        val pivotGlowR = minDim * 0.085f
        shaderMatrix.reset()
        shaderMatrix.setScale(pivotGlowR, pivotGlowR)
        shaderMatrix.postTranslate(cx, cy)
        centerPivotGlowShader.setLocalMatrix(shaderMatrix)
        additiveFillPaint.shader = centerPivotGlowShader
        additiveFillPaint.alpha = 180
        canvas.drawCircle(cx, cy, pivotGlowR, additiveFillPaint)
        additiveFillPaint.shader = null

        // Whisper-thin 90-degree hairline guide
        trailLinePaint.color = Color.argb(42, 245, 158, 11)
        trailLinePaint.strokeWidth = 0.7f * scale
        val span = minDim * 0.36f
        canvas.drawLine(cx - span, cy, cx + span, cy, trailLinePaint)

        // Glowing micro-dots along the 90-degree horizon
        val dotRadius = 1.15f * scale
        for (i in 0 until RoLiVaPhysicsEngine.PENDULUM_COUNT) {
            val px = cx + physics.standbyXNorm[i] * minDim
            additiveFillPaint.color = physics.pendulumColors[i]
            additiveFillPaint.alpha = 195
            canvas.drawCircle(px, cy, dotRadius, additiveFillPaint)
        }
        // Crisp center pivot pinpoint
        additiveFillPaint.color = Color.rgb(255, 247, 237)
        additiveFillPaint.alpha = 235
        canvas.drawCircle(cx, cy, 2.0f * scale, additiveFillPaint)
    }

    private fun drawPendulumChaosWeb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        physics: RoLiVaPhysicsEngine,
        orbitBlend: Float,
        energy: Float
    ) {
        val fade = (1f - orbitBlend).coerceIn(0f, 1f)
        // Low alpha (0.22-0.35) razor-thin glowing line segments (lineWidth = 1.1)
        val lineAlpha = ((0.22f + energy * 0.13f).coerceIn(0.22f, 0.35f) * fade * 255f)
            .roundToInt().coerceIn(0, 255)
        val headAlpha = ((0.55f + energy * 0.35f).coerceIn(0.55f, 0.92f) * fade * 255f)
            .roundToInt().coerceIn(0, 255)

        trailLinePaint.strokeWidth = 1.1f * scale
        val headRadius = 1.15f * scale

        for (i in 0 until RoLiVaPhysicsEngine.PENDULUM_COUNT) {
            val x0 = cx + physics.prevBob2X[i] * minDim
            val y0 = cy + physics.prevBob2Y[i] * minDim
            val x1 = cx + physics.bob2X[i] * minDim
            val y1 = cy + physics.bob2Y[i] * minDim
            val col = physics.pendulumColors[i]

            trailLinePaint.color = col
            trailLinePaint.alpha = lineAlpha
            canvas.drawLine(x0, y0, x1, y1, trailLinePaint)

            additiveFillPaint.color = col
            additiveFillPaint.alpha = headAlpha
            canvas.drawCircle(x1, y1, headRadius, additiveFillPaint)
        }

        // Subtle dark central pivot void so butterfly chaos blooms around a clean dark eye
        val voidR = minDim * 0.042f
        shaderMatrix.reset()
        shaderMatrix.setScale(voidR, voidR)
        shaderMatrix.postTranslate(cx, cy)
        centerVoidMaskShader.setLocalMatrix(shaderMatrix)
        sourceOverFillPaint.shader = centerVoidMaskShader
        sourceOverFillPaint.alpha = (185 * fade).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, voidR, sourceOverFillPaint)
        sourceOverFillPaint.shader = null
    }

    private fun drawDistantStars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        physics: RoLiVaPhysicsEngine
    ) {
        for (s in 0 until RoLiVaPhysicsEngine.STAR_COUNT) {
            val alpha = (physics.starAlpha[s] * 215f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue
            additiveFillPaint.color = physics.starColors[s]
            additiveFillPaint.alpha = alpha
            canvas.drawCircle(
                cx + physics.starX[s] * minDim,
                cy + physics.starY[s] * minDim,
                physics.starSizeDp[s] * scale,
                additiveFillPaint
            )
        }
    }

    private fun drawAccretionDiskPass(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        physics: RoLiVaPhysicsEngine,
        isFrontPass: Boolean,
        alphaScale: Float,
        energy: Float
    ) {
        val baseStreakAlpha = ((0.30f + energy * 0.24f) * alphaScale).coerceIn(0f, 0.72f)
        for (i in 0 until RoLiVaPhysicsEngine.DISK_STREAM_COUNT) {
            val isFront = physics.diskSinAngle[i] >= 0f
            if (isFront != isFrontPass) continue

            val radialT = physics.diskRadialT[i]
            val thermalBoost = (1f - radialT * 0.55f) * (if (isFrontPass) 1.0f else 0.78f)
            val streakAlpha = (baseStreakAlpha * thermalBoost * 255f).roundToInt().coerceIn(0, 255)
            if (streakAlpha <= 1) continue

            val x0 = cx + physics.diskPrevX[i] * minDim
            val y0 = cy + physics.diskPrevY[i] * minDim
            val xm = cx + physics.diskMidX[i] * minDim
            val ym = cy + physics.diskMidY[i] * minDim
            val x1 = cx + physics.diskCurrX[i] * minDim
            val y1 = cy + physics.diskCurrY[i] * minDim

            val col = physics.diskColors[i]
            trailLinePaint.color = col
            trailLinePaint.alpha = streakAlpha
            trailLinePaint.strokeWidth = (1.15f + (1f - radialT) * 0.85f) * physics.diskStrokeScale[i] * scale
            canvas.drawLine(x0, y0, xm, ym, trailLinePaint)
            canvas.drawLine(xm, ym, x1, y1, trailLinePaint)
        }
    }

    private fun drawEventHorizonAndPhotonRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        horizonScale: Float,
        energy: Float,
        isSpeaking: Boolean
    ) {
        val horizonR = minDim * RoLiVaPhysicsEngine.EVENT_HORIZON_RADIUS_NORM * horizonScale
        if (horizonR <= 1f) return

        val pulseBoost = if (isSpeaking) energy else energy * 0.35f
        val haloR = horizonR * (1.55f + pulseBoost * 0.35f)

        // Outer photon-ring radial halo in ADD so it illuminates surrounding space without muddying black core
        shaderMatrix.reset()
        shaderMatrix.setScale(haloR, haloR)
        shaderMatrix.postTranslate(cx, cy)
        photonHaloShader.setLocalMatrix(shaderMatrix)
        additiveFillPaint.shader = photonHaloShader
        additiveFillPaint.alpha = ((0.65f + pulseBoost * 0.35f).coerceIn(0f, 1f) * 255f).roundToInt()
        canvas.drawCircle(cx, cy, haloR, additiveFillPaint)
        additiveFillPaint.shader = null

        // Strict source-over pitch-black #000000 Event Horizon occluding back disk
        sourceOverFillPaint.color = Color.BLACK
        sourceOverFillPaint.alpha = 255
        canvas.drawCircle(cx, cy, horizonR, sourceOverFillPaint)

        // Razor-thin luminous white-gold inner photon ring rim
        sourceOverRingPaint.color = Color.rgb(255, 251, 235)
        sourceOverRingPaint.alpha = ((0.72f + pulseBoost * 0.28f).coerceIn(0f, 1f) * 255f).roundToInt()
        sourceOverRingPaint.strokeWidth = (1.35f + pulseBoost * 0.85f) * scale
        canvas.drawCircle(cx, cy, horizonR, sourceOverRingPaint)
    }

    private fun drawSupernovaExit(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minDim: Float,
        scale: Float,
        physics: RoLiVaPhysicsEngine
    ) {
        // Phase 1 singularity pinpoint glow
        if (physics.singularityIntensity > 0.01f) {
            val coreR = minDim * (0.045f + physics.singularityIntensity * 0.085f)
            shaderMatrix.reset()
            shaderMatrix.setScale(coreR, coreR)
            shaderMatrix.postTranslate(cx, cy)
            photonHaloShader.setLocalMatrix(shaderMatrix)
            additiveFillPaint.shader = photonHaloShader
            additiveFillPaint.alpha = (physics.singularityIntensity * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, coreR, additiveFillPaint)
            additiveFillPaint.shader = null

            additiveFillPaint.color = Color.rgb(255, 253, 240)
            additiveFillPaint.alpha = (physics.singularityIntensity * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, 2.5f * scale * (1f + physics.singularityIntensity), additiveFillPaint)
        }

        // Phase 2 core detonation flash
        if (physics.flashIntensity > 0.01f) {
            val flashR = minDim * (0.14f + physics.flashIntensity * 0.34f)
            shaderMatrix.reset()
            shaderMatrix.setScale(flashR, flashR)
            shaderMatrix.postTranslate(cx, cy)
            supernovaFlashShader.setLocalMatrix(shaderMatrix)
            additiveFillPaint.shader = supernovaFlashShader
            additiveFillPaint.alpha = (physics.flashIntensity * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, flashR, additiveFillPaint)
            additiveFillPaint.shader = null
        }

        // Phase 2/3 expanding crisp thin shockwave ring
        if (physics.shockwaveAlpha > 0.01f && physics.shockwaveRadiusNorm > 0.005f) {
            shockwavePaint.color = if (physics.exitPhase <= 2) {
                Color.rgb(255, 247, 237)
            } else {
                Color.rgb(220, 38, 38)
            }
            shockwavePaint.alpha = (physics.shockwaveAlpha * 245f).roundToInt().coerceIn(0, 255)
            shockwavePaint.strokeWidth = 2.0f * scale
            canvas.drawCircle(cx, cy, physics.shockwaveRadiusNorm * minDim, shockwavePaint)
        }

        // Phase 2/3 160 high-velocity cooling sparks (white -> gold -> crimson)
        if (physics.sparkAlpha > 0.01f && physics.exitPhase >= 2) {
            val sparkColor = RoLiVaPhysicsEngine.interpolateSparkCoolingColor(physics.sparkTempProgress)
            val sAlpha = (physics.sparkAlpha * 255f).roundToInt().coerceIn(0, 255)
            trailLinePaint.color = sparkColor
            trailLinePaint.alpha = sAlpha
            additiveFillPaint.color = sparkColor
            additiveFillPaint.alpha = sAlpha

            for (k in 0 until RoLiVaPhysicsEngine.SPARK_COUNT) {
                val x0 = cx + physics.sparkPrevX[k] * minDim
                val y0 = cy + physics.sparkPrevY[k] * minDim
                val x1 = cx + physics.sparkX[k] * minDim
                val y1 = cy + physics.sparkY[k] * minDim
                val sparkSize = physics.sparkSizeScale[k] * scale
                trailLinePaint.strokeWidth = 1.35f * sparkSize
                canvas.drawLine(x0, y0, x1, y1, trailLinePaint)
                canvas.drawCircle(x1, y1, 1.35f * sparkSize, additiveFillPaint)
            }
        }
    }

    private fun ensureBufferCanvas(targetWidth: Float, targetHeight: Float): Canvas? {
        val maxSide = 1080f
        val scaleDown = min(1f, maxSide / maxOf(targetWidth, targetHeight))
        val desiredW = (targetWidth * scaleDown).roundToInt().coerceAtLeast(1)
        val desiredH = (targetHeight * scaleDown).roundToInt().coerceAtLeast(1)

        if (bufferBitmap == null || bufferWidth != desiredW || bufferHeight != desiredH) {
            bufferBitmap?.recycle()
            val bmp = Bitmap.createBitmap(desiredW, desiredH, Bitmap.Config.ARGB_8888)
            val cvs = Canvas(bmp)
            cvs.drawColor(Color.BLACK)
            bufferBitmap = bmp
            bufferCanvas = cvs
            bufferWidth = desiredW
            bufferHeight = desiredH
            bufferDensityScale = scaleDown
            readyFrameCleared = false
        }
        return bufferCanvas
    }

    fun release() {
        bufferBitmap?.recycle()
        bufferBitmap = null
        bufferCanvas = null
        bufferWidth = 0
        bufferHeight = 0
    }
}
