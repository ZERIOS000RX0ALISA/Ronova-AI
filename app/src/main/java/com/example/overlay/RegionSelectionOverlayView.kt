package com.example.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen interactive crimson rectangle selector used by Orb 2 -> Spot / Region Translate.
 * Normalizes the dragged rectangle into [0f..1f] coordinates for crop OCR.
 */
class RegionSelectionOverlayView(
    context: Context,
    private val onRegionSelected: (RectF) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private var startX = 0f
    private var startY = 0f
    private var currentX = 0f
    private var currentY = 0f
    private var isDragging = false

    private val scrimPaint = Paint().apply {
        color = 0x66000000
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint().apply {
        color = 0x33DC143C
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFDC143C.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private val selectionRect = RectF()

    init {
        setWillNotDraw(false)
        val banner = FloatingOverlayViews.makeCardContainer(context, radiusDp = 18f, strokeDp = 1f)
        val row = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpInt(14), dpInt(8), dpInt(10), dpInt(8))
        }
        val hint = TextView(context).apply {
            text = "Drag over text to translate"
            setTextColor(0xFFE5E5EA.toInt())
            textSize = 13f
        }
        val cancelBtn = FloatingOverlayViews.makeActionButton(context, "Cancel", isCrimson = true) {
            onCancel()
        }
        row.addView(hint, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dpInt(10) })
        row.addView(cancelBtn)
        banner.addView(row)

        val bannerLp = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dpInt(42)
        }
        addView(banner, bannerLp)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                currentX = event.x
                currentY = event.y
                isDragging = true
                updateSelectionRect()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    currentX = event.x
                    currentY = event.y
                    updateSelectionRect()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                isDragging = false
                updateSelectionRect()
                val minSide = dp(24f)
                if (selectionRect.width() >= minSide && selectionRect.height() >= minSide && width > 0 && height > 0) {
                    val normalized = RectF(
                        (selectionRect.left / width.toFloat()).coerceIn(0f, 1f),
                        (selectionRect.top / height.toFloat()).coerceIn(0f, 1f),
                        (selectionRect.right / width.toFloat()).coerceIn(0f, 1f),
                        (selectionRect.bottom / height.toFloat()).coerceIn(0f, 1f)
                    )
                    onRegionSelected(normalized)
                } else {
                    selectionRect.setEmpty()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                selectionRect.setEmpty()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateSelectionRect() {
        selectionRect.set(
            min(startX, currentX),
            min(startY, currentY),
            max(startX, currentX),
            max(startY, currentY)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        if (!selectionRect.isEmpty) {
            canvas.drawRect(selectionRect, fillPaint)
            canvas.drawRect(selectionRect, borderPaint)
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun dpInt(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
