package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.domain.overlay.PinnedBoxGeometryCalculator
import com.example.localization.AppStrings
import com.example.localization.RonovaLocalization
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Persistent draggable & corner-resizable Game/Dialogue Translation Frame ("Pin Box")
 * for Orb 2 -> Screen.
 *
 * Uses a translucent crimson-bordered capture frame + a docked slim top mini-bar window
 * so enabling Lock/Passthrough makes the entire dialogue frame touch-transparent (FLAG_NOT_TOUCHABLE)
 * to underlying games while keeping Unlock, Translate, Auto-Watch, and Close interactive.
 */
class PinnedTranslationFrameController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val windowType: Int,
    private val screenMetricsProvider: () -> Pair<Int, Int>,
    private val onTranslateNow: () -> Unit,
    private val onToggleAutoWatch: (Boolean) -> Unit,
    private val onToggleLanguage: () -> Unit,
    private val onClose: () -> Unit
) {
    private var frameRoot: FrameLayout? = null
    private var frameLp: WindowManager.LayoutParams? = null
    private var miniBarRoot: LinearLayout? = null
    private var miniBarLp: WindowManager.LayoutParams? = null

    private var translationTextView: TextView? = null
    private var langChipView: TextView? = null
    private var autoBtn: TextView? = null
    private var lockBtn: TextView? = null
    private var translateBtn: TextView? = null
    private var resizeLeftHandle: View? = null
    private var resizeRightHandle: View? = null
    private var frameBorderOverlay: View? = null

    var isAutoWatchEnabled: Boolean = false
        private set
    var isPassthroughLocked: Boolean = false
        private set
    var isShowing: Boolean = false
        private set

    private fun dp(v: Float): Int = FloatingOverlayViews.dp(context, v)

    fun show(targetArabic: Boolean) {
        if (isShowing) return
        val strings = RonovaLocalization.currentStrings(context)
        val (screenW, screenH) = screenMetricsProvider()

        val initialW = (screenW * 0.84f).roundToInt().coerceIn(dp(200f), dp(420f))
        val initialH = dp(156f)
        val barHeight = dp(34f)
        val minTop = barHeight + dp(28f)
        val clamped = PinnedBoxGeometryCalculator.clampFrameBounds(
            x = (screenW - initialW) / 2,
            y = (screenH * 0.56f).roundToInt().coerceAtLeast(minTop),
            width = initialW,
            height = initialH,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            minWidthPx = dp(170f),
            minHeightPx = dp(96f),
            marginPx = dp(6f)
        )
        val safeY = clamped.y.coerceAtLeast(minTop)

        val frame = buildFrameView(strings)
        val fLp = WindowManager.LayoutParams(
            clamped.width,
            clamped.height,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clamped.x
            y = safeY
        }

        val miniBar = buildMiniBarView(strings, targetArabic)
        val bLp = WindowManager.LayoutParams(
            clamped.width.coerceAtLeast(dp(220f)),
            barHeight,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clamped.x
            y = (safeY - barHeight - dp(2f)).coerceAtLeast(dp(18f))
        }

        attachMiniBarDragHandler(miniBar)
        attachResizeHandler(resizeLeftHandle!!, isBottomLeft = true)
        attachResizeHandler(resizeRightHandle!!, isBottomLeft = false)

        runCatching {
            windowManager.addView(frame, fLp)
            windowManager.addView(miniBar, bLp)
            frameRoot = frame
            frameLp = fLp
            miniBarRoot = miniBar
            miniBarLp = bLp
            isShowing = true
        }
    }

    fun dismiss() {
        isShowing = false
        isAutoWatchEnabled = false
        isPassthroughLocked = false
        frameRoot?.let { runCatching { windowManager.removeView(it) } }
        miniBarRoot?.let { runCatching { windowManager.removeView(it) } }
        frameRoot = null
        frameLp = null
        miniBarRoot = null
        miniBarLp = null
        translationTextView = null
        langChipView = null
        autoBtn = null
        lockBtn = null
        translateBtn = null
        resizeLeftHandle = null
        resizeRightHandle = null
        frameBorderOverlay = null
    }

    fun setTemporarilyHiddenForCapture(hidden: Boolean) {
        val vis = if (hidden) View.INVISIBLE else View.VISIBLE
        frameRoot?.visibility = vis
        miniBarRoot?.visibility = vis
    }

    fun captureNormalizedCrop(): RectF? {
        val lp = frameLp ?: return null
        val (screenW, screenH) = screenMetricsProvider()
        val norm = PinnedBoxGeometryCalculator.toNormalizedCrop(
            captureLeftPx = lp.x,
            captureTopPx = lp.y,
            captureRightPx = lp.x + lp.width,
            captureBottomPx = lp.y + lp.height,
            screenWidthPx = screenW,
            screenHeightPx = screenH
        ) ?: return null
        return RectF(norm.left, norm.top, norm.right, norm.bottom)
    }

    fun updateLanguageChip(targetArabic: Boolean) {
        langChipView?.text = if (targetArabic) "→ AR" else "→ EN"
    }

    fun setTranslationText(text: String) {
        translationTextView?.text = text
    }

    fun setAutoWatchEnabled(enabled: Boolean) {
        isAutoWatchEnabled = enabled
        val strings = RonovaLocalization.currentStrings(context)
        autoBtn?.apply {
            text = if (enabled) strings.pinAutoOn else strings.pinAutoOff
            setTextColor(if (enabled) Color.WHITE else FloatingOverlayViews.TEXT_PRIMARY)
            background = pillDrawable(
                fillColor = if (enabled) FloatingOverlayViews.CRIMSON_PRIMARY else FloatingOverlayViews.OBSIDIAN_SURFACE,
                strokeColor = if (enabled) Color.WHITE else 0xFF4F1320.toInt()
            )
        }
    }

    private fun buildFrameView(strings: AppStrings): FrameLayout {
        val root = FrameLayout(context)

        val borderLayer = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(0x280B0B0D)
                setStroke(dp(1.8f).coerceAtLeast(1), FloatingOverlayViews.CRIMSON_PRIMARY)
            }
        }
        frameBorderOverlay = borderLayer
        root.addView(
            borderLayer,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        val textCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10f).toFloat()
                setColor(0xCC0B0B0D.toInt())
            }
        }
        val outText = TextView(context).apply {
            text = strings.pinBoxHint
            textSize = 13f
            setTextColor(FloatingOverlayViews.TEXT_PRIMARY)
            setLineSpacing(0f, 1.18f)
            textDirection = View.TEXT_DIRECTION_LOCALE
        }
        translationTextView = outText
        textCard.addView(outText)
        scroll.addView(textCard)

        val scrollLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(8f)
            rightMargin = dp(8f)
            bottomMargin = dp(10f)
            topMargin = dp(8f)
        }
        root.addView(scroll, scrollLp)

        val leftCorner = makeCornerHandle()
        val rightCorner = makeCornerHandle()
        resizeLeftHandle = leftCorner
        resizeRightHandle = rightCorner

        root.addView(
            leftCorner,
            FrameLayout.LayoutParams(dp(24f), dp(24f)).apply {
                gravity = Gravity.BOTTOM or Gravity.START
            }
        )
        root.addView(
            rightCorner,
            FrameLayout.LayoutParams(dp(24f), dp(24f)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
            }
        )

        return root
    }

    private fun buildMiniBarView(strings: AppStrings, targetArabic: Boolean): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(3f), dp(6f), dp(3f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(0xEB141418.toInt())
                setStroke(dp(1.2f).coerceAtLeast(1), FloatingOverlayViews.CRIMSON_PRIMARY)
            }
            elevation = dp(8f).toFloat()
        }

        val dragTitle = TextView(context).apply {
            text = "⠿ ${strings.pinBoxTitle}"
            textSize = 10.5f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            paint.isFakeBoldText = true
            setTextColor(FloatingOverlayViews.CRIMSON_PRIMARY)
            setPadding(0, 0, dp(4f), 0)
        }

        val translateButton = makeMiniPillButton(strings.pinTranslateNow, isPrimary = true) {
            onTranslateNow()
        }
        translateBtn = translateButton

        val autoButton = makeMiniPillButton(strings.pinAutoOff, isPrimary = false) {
            setAutoWatchEnabled(!isAutoWatchEnabled)
            onToggleAutoWatch(isAutoWatchEnabled)
        }
        autoBtn = autoButton

        val langChip = makeMiniPillButton(if (targetArabic) "→ AR" else "→ EN", isPrimary = false) {
            onToggleLanguage()
        }
        langChipView = langChip

        val lockButton = makeMiniPillButton(strings.pinLock, isPrimary = false) {
            togglePassthroughLock()
        }
        lockBtn = lockButton

        val closeBtn = TextView(context).apply {
            text = "✕"
            textSize = 13f
            setTextColor(FloatingOverlayViews.TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(26f)
            minHeight = dp(26f)
            setOnClickListener { onClose() }
        }

        bar.addView(dragTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(translateButton, miniMarginLp())
        bar.addView(autoButton, miniMarginLp())
        bar.addView(langChip, miniMarginLp())
        bar.addView(lockButton, miniMarginLp())
        bar.addView(closeBtn)

        return bar
    }

    private fun togglePassthroughLock() {
        val frame = frameRoot ?: return
        val fLp = frameLp ?: return
        val strings = RonovaLocalization.currentStrings(context)
        isPassthroughLocked = !isPassthroughLocked

        if (isPassthroughLocked) {
            fLp.flags = fLp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            resizeLeftHandle?.visibility = View.GONE
            resizeRightHandle?.visibility = View.GONE
            frameBorderOverlay?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(0x140B0B0D)
                setStroke(dp(1.2f).coerceAtLeast(1), 0xAAFF4B6E.toInt())
            }
            lockBtn?.apply {
                text = strings.pinUnlock
                setTextColor(Color.WHITE)
                background = pillDrawable(FloatingOverlayViews.CRIMSON_DARK, FloatingOverlayViews.CRIMSON_PRIMARY)
            }
        } else {
            fLp.flags = fLp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            resizeLeftHandle?.visibility = View.VISIBLE
            resizeRightHandle?.visibility = View.VISIBLE
            frameBorderOverlay?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(0x280B0B0D)
                setStroke(dp(1.8f).coerceAtLeast(1), FloatingOverlayViews.CRIMSON_PRIMARY)
            }
            lockBtn?.apply {
                text = strings.pinLock
                setTextColor(FloatingOverlayViews.TEXT_PRIMARY)
                background = pillDrawable(FloatingOverlayViews.OBSIDIAN_SURFACE, 0xFF4F1320.toInt())
            }
        }
        runCatching { windowManager.updateViewLayout(frame, fLp) }
    }

    private fun attachMiniBarDragHandler(miniBar: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startFrameX = 0
        var startFrameY = 0
        var dragging = false

        miniBar.setOnTouchListener { _, event ->
            val fLp = frameLp ?: return@setOnTouchListener false
            val bLp = miniBarLp ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startFrameX = fLp.x
                    startFrameY = fLp.y
                    dragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging && !isPassthroughLocked) {
                        val (screenW, screenH) = screenMetricsProvider()
                        val minTop = bLp.height + dp(20f)
                        val clamped = PinnedBoxGeometryCalculator.clampFrameBounds(
                            x = startFrameX + dx,
                            y = (startFrameY + dy).coerceAtLeast(minTop),
                            width = fLp.width,
                            height = fLp.height,
                            screenWidthPx = screenW,
                            screenHeightPx = screenH,
                            minWidthPx = dp(170f),
                            minHeightPx = dp(96f),
                            marginPx = dp(6f)
                        )
                        applyBoundsToWindows(clamped, minTop)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging
                else -> false
            }
        }
    }

    private fun attachResizeHandler(handle: View, isBottomLeft: Boolean) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var startW = 0
        var startH = 0

        handle.setOnTouchListener { _, event ->
            if (isPassthroughLocked) return@setOnTouchListener false
            val fLp = frameLp ?: return@setOnTouchListener false
            val bLp = miniBarLp ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = fLp.x
                    startY = fLp.y
                    startW = fLp.width
                    startH = fLp.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    val (screenW, screenH) = screenMetricsProvider()
                    val minTop = bLp.height + dp(20f)
                    val resized = PinnedBoxGeometryCalculator.resizeFromBottomCorner(
                        startX = startX,
                        startY = startY,
                        startWidth = startW,
                        startHeight = startH,
                        deltaX = dx,
                        deltaY = dy,
                        isBottomLeftCorner = isBottomLeft,
                        screenWidthPx = screenW,
                        screenHeightPx = screenH,
                        minWidthPx = dp(170f),
                        minHeightPx = dp(96f),
                        marginPx = dp(6f)
                    )
                    applyBoundsToWindows(resized, minTop)
                    true
                }
                else -> true
            }
        }
    }

    private fun applyBoundsToWindows(bounds: com.example.domain.overlay.PinnedBoxBounds, minTop: Int) {
        val frame = frameRoot ?: return
        val fLp = frameLp ?: return
        val bar = miniBarRoot ?: return
        val bLp = miniBarLp ?: return

        val safeY = bounds.y.coerceAtLeast(minTop)
        fLp.x = bounds.x
        fLp.y = safeY
        fLp.width = bounds.width
        fLp.height = bounds.height

        bLp.x = bounds.x
        bLp.y = (safeY - bLp.height - dp(2f)).coerceAtLeast(dp(18f))
        bLp.width = bounds.width.coerceAtLeast(dp(220f))

        runCatching {
            windowManager.updateViewLayout(frame, fLp)
            windowManager.updateViewLayout(bar, bLp)
        }
    }

    private fun makeMiniPillButton(label: String, isPrimary: Boolean, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 10f
            isSingleLine = true
            setTextColor(if (isPrimary) Color.WHITE else FloatingOverlayViews.TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
            background = pillDrawable(
                fillColor = if (isPrimary) FloatingOverlayViews.CRIMSON_PRIMARY else FloatingOverlayViews.OBSIDIAN_SURFACE,
                strokeColor = if (isPrimary) FloatingOverlayViews.CRIMSON_PRIMARY else 0xFF4F1320.toInt()
            )
            setOnClickListener { onClick() }
        }
    }

    private fun makeCornerHandle(): View {
        return View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(FloatingOverlayViews.CRIMSON_PRIMARY)
                setStroke(dp(1.2f).coerceAtLeast(1), Color.WHITE)
            }
        }
    }

    private fun pillDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8f).toFloat()
            setColor(fillColor)
            setStroke(dp(1f).coerceAtLeast(1), strokeColor)
        }
    }

    private fun miniMarginLp(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(4f)
        }
    }
}
