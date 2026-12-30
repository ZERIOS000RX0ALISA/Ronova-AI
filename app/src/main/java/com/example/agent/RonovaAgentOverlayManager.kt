package com.example.agent

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class RonovaAgentOverlayManager(context: Context) {

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootContainer: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var dotView: View? = null
    private var dotAnimator: ValueAnimator? = null
    private var pillRow: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var stopButtonView: TextView? = null

    private var approvalCard: LinearLayout? = null
    private var approvalActionText: TextView? = null
    private var approvalReasonText: TextView? = null

    private var onStopCallback: (() -> Unit)? = null
    private var onApproveCallback: (() -> Unit)? = null
    private var onDenyCallback: (() -> Unit)? = null

    fun setCallbacks(
        onStop: () -> Unit,
        onApprove: () -> Unit,
        onDeny: () -> Unit
    ) {
        onStopCallback = onStop
        onApproveCallback = onApprove
        onDenyCallback = onDeny
    }

    fun showOrUpdatePill(statusText: String) {
        mainHandler.post {
            if (!canShowOverlay()) return@post
            ensureAttached()
            val card = approvalCard ?: return@post
            val pill = pillRow ?: return@post
            card.visibility = View.GONE
            pill.visibility = View.VISIBLE
            statusTextView?.text = statusText
            updateContainerStyle(isApprovalExpanded = false)
        }
    }

    fun showApprovalCard(
        actionLabel: String,
        approvalReason: String,
        layer: String? = null,
        command: String? = null
    ) {
        mainHandler.post {
            if (!canShowOverlay()) return@post
            ensureAttached()
            val card = approvalCard ?: return@post
            val pill = pillRow ?: return@post
            pill.visibility = View.GONE
            card.visibility = View.VISIBLE
            approvalActionText?.text = if (!layer.isNullOrBlank()) {
                "$actionLabel [$layer]"
            } else {
                actionLabel
            }
            val combinedReason = buildString {
                if (!command.isNullOrBlank()) {
                    append(command.trim())
                    append('\n')
                }
                append(
                    approvalReason.ifBlank {
                        "Confirm before executing this write action."
                    }
                )
            }
            approvalReasonText?.text = combinedReason
            updateContainerStyle(isApprovalExpanded = true)
        }
    }

    fun hide() {
        mainHandler.post {
            dotAnimator?.cancel()
            dotAnimator = null
            val view = rootContainer
            rootContainer = null
            pillRow = null
            approvalCard = null
            dotView = null
            statusTextView = null
            stopButtonView = null
            approvalActionText = null
            approvalReasonText = null
            val wm = windowManager
            if (view != null && wm != null) {
                runCatching { wm.removeViewImmediate(view) }
            }
        }
    }

    private fun canShowOverlay(): Boolean {
        return windowManager != null && runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureAttached() {
        val wm = windowManager ?: return
        if (rootContainer != null) return

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }
        layoutParams = params

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(8).toFloat()
        }

        // --- 1. Collapsed Compact Floating Pill ---
        val pill = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
        }

        val dot = View(appContext).apply {
            val sizePx = dp(8)
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_CRIMSON)
            }
        }
        dotView = dot

        dotAnimator?.cancel()
        dotAnimator = ValueAnimator.ofFloat(0.4f, 1.0f).apply {
            duration = 750L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val a = anim.animatedValue as Float
                dot.alpha = a
                val scale = 0.88f + 0.24f * a
                dot.scaleX = scale
                dot.scaleY = scale
            }
            start()
        }

        val statusTv = TextView(appContext).apply {
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(200)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
        }
        statusTextView = statusTv

        val stopBtn = TextView(appContext).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(34)
            minWidth = dp(56)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(17).toFloat()
                setColor(COLOR_CRIMSON)
            }
            contentDescription = "Stop Ronova Agent"
            setOnClickListener {
                onStopCallback?.invoke()
            }
        }
        stopButtonView = stopBtn

        pill.addView(dot)
        pill.addView(statusTv)
        pill.addView(stopBtn)
        pillRow = pill

        // --- 2. Expanded Red-List Approval Card ---
        val card = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                dp(304),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val headerRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }
        val headerTitle = TextView(appContext).apply {
            text = "APPROVAL REQUIRED"
            setTextColor(COLOR_FLARE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(headerTitle)

        val actionTv = TextView(appContext).apply {
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4)
            }
        }
        approvalActionText = actionTv

        val reasonTv = TextView(appContext).apply {
            setTextColor(COLOR_TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        approvalReasonText = reasonTv

        val buttonsRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val denyBtn = TextView(appContext).apply {
            text = "Deny / Stop"
            setTextColor(COLOR_FLARE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(42)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(COLOR_ELEVATED)
                setStroke(dp(1), COLOR_BORDER_SUBTLE)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onDenyCallback?.invoke() }
        }

        val approveBtn = TextView(appContext).apply {
            text = "Approve"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(42)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(COLOR_CRIMSON)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onApproveCallback?.invoke() }
        }

        buttonsRow.addView(denyBtn)
        buttonsRow.addView(approveBtn)

        card.addView(headerRow)
        card.addView(actionTv)
        card.addView(reasonTv)
        card.addView(buttonsRow)
        approvalCard = card

        container.addView(pill)
        container.addView(card)

        // Smooth drag-to-reposition gesture on container
        val touchSlop = ViewConfiguration.get(appContext).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        container.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        lp.x = initialX + dx
                        lp.y = initialY + dy
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    isDragging
                }
                else -> isDragging
            }
        }

        rootContainer = container
        updateContainerStyle(isApprovalExpanded = false)
        runCatching {
            wm.addView(container, params)
        }.onFailure {
            rootContainer = null
        }
    }

    private fun updateContainerStyle(isApprovalExpanded: Boolean) {
        val container = rootContainer ?: return
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(if (isApprovalExpanded) 18 else 24).toFloat()
            setColor(if (isApprovalExpanded) COLOR_SURFACE else COLOR_OBSIDIAN)
            setStroke(
                dp(1),
                if (isApprovalExpanded) COLOR_CRIMSON else COLOR_CRIMSON_SUBTLE_RING
            )
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            appContext.resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val COLOR_OBSIDIAN = 0xFF0B0B0D.toInt()
        private const val COLOR_SURFACE = 0xFF141417.toInt()
        private const val COLOR_ELEVATED = 0xFF1C1C21.toInt()
        private const val COLOR_BORDER_SUBTLE = 0xFF26262C.toInt()
        private const val COLOR_CRIMSON = 0xFFDC2626.toInt()
        private const val COLOR_FLARE = 0xFFEF4444.toInt()
        private const val COLOR_CRIMSON_SUBTLE_RING = 0x88DC2626.toInt()
        private const val COLOR_TEXT_PRIMARY = 0xFFEAECEF.toInt()
        private const val COLOR_TEXT_MUTED = 0xFF8E9099.toInt()
    }
}
