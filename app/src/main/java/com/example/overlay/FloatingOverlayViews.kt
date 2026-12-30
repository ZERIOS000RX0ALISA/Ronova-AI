package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.example.domain.agent.AgentSafetyMode
import com.example.domain.overlay.FloatingScheduledTask
import com.example.domain.overlay.RadialArcLayoutCalculator
import com.example.localization.RonovaLocalization

/**
 * Obsidian & Crimson UI builders for all Dynamic Radial Arc sub-orbs, Quick Chat top card (<50% width)
 * & bottom bar, Translation bubble, Scheduled Agent Tasks notepad, Live Agent bar, and Quick Hub panels.
 */
object FloatingOverlayViews {

    const val OBSIDIAN_BG = 0xEE0B0B0D.toInt()
    const val OBSIDIAN_SURFACE = 0xFF141418.toInt()
    const val CRIMSON_PRIMARY = 0xFFDC143C.toInt()
    const val CRIMSON_DARK = 0xFF7A0B20.toInt()
    const val TEXT_PRIMARY = 0xFFF2F2F7.toInt()
    const val TEXT_MUTED = 0xFFA1A1AA.toInt()
    const val GREEN_ONLINE = 0xFF10B981.toInt()

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun makeCardContainer(
        context: Context,
        radiusDp: Float = 16f,
        strokeDp: Float = 1.1f,
        bgColor: Int = OBSIDIAN_BG,
        strokeColor: Int = CRIMSON_PRIMARY
    ): FrameLayout {
        val strings = RonovaLocalization.currentStrings(context)
        return FrameLayout(context).apply {
            layoutDirection = if (strings.language.isRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, radiusDp)
                setColor(bgColor)
                setStroke(dp(context, strokeDp).coerceAtLeast(1), strokeColor)
            }
            elevation = valuePx(context, 10f)
        }
    }

    fun makeActionButton(
        context: Context,
        label: String,
        isCrimson: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            textSize = 12f
            isSingleLine = true
            setTextColor(if (isCrimson) Color.WHITE else TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(dp(context, 11f), dp(context, 7f), dp(context, 11f), dp(context, 7f))
            minHeight = dp(context, 36f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 12f)
                setColor(if (isCrimson) CRIMSON_PRIMARY else OBSIDIAN_SURFACE)
                setStroke(dp(context, 1f).coerceAtLeast(1), if (isCrimson) CRIMSON_PRIMARY else 0xFF3A1A22.toInt())
            }
            setOnClickListener { onClick() }
        }
    }

    fun makeArcSubOrbView(
        context: Context,
        label: String,
        @DrawableRes iconRes: Int,
        isKillSwitch: Boolean = false,
        isMini: Boolean = false,
        onClick: () -> Unit
    ): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { onClick() }
        }
        val circleSize = dp(context, if (isMini) 38f else 44f)
        val iconCircle = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isKillSwitch) CRIMSON_PRIMARY else OBSIDIAN_SURFACE)
                setStroke(dp(context, 1.6f).coerceAtLeast(1), if (isKillSwitch) Color.WHITE else CRIMSON_PRIMARY)
            }
            elevation = valuePx(context, 8f)
        }
        val icon = ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
            val pad = dp(context, if (isMini) 8f else 10f)
            setPadding(pad, pad, pad, pad)
        }
        iconCircle.addView(icon, FrameLayout.LayoutParams(circleSize, circleSize))
        container.addView(iconCircle, LinearLayout.LayoutParams(circleSize, circleSize))

        val pill = TextView(context).apply {
            text = label
            textSize = if (isMini) 9.5f else 10f
            isSingleLine = true
            setTextColor(if (isKillSwitch) Color.WHITE else TEXT_PRIMARY)
            setPadding(dp(context, 6f), dp(context, 1.5f), dp(context, 6f), dp(context, 1.5f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 8f)
                setColor(if (isKillSwitch) CRIMSON_DARK else OBSIDIAN_BG)
                setStroke(1, CRIMSON_PRIMARY)
            }
        }
        val pillLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 3f)
        }
        container.addView(pill, pillLp)
        return container
    }

    data class QuickChatTopCardHandles(
        val root: View,
        val headerLabel: TextView,
        val bodyText: TextView,
        val speakButton: TextView,
        val copyButton: TextView
    )

    /**
     * Builds the Quick Chat top response card strictly capped below 50% of screen width.
     */
    fun createQuickChatTopCard(
        context: Context,
        screenWidthPx: Int,
        title: String,
        initialBody: String,
        onCopy: (String) -> Unit,
        onSpeakToggle: (String) -> Unit,
        onDismiss: () -> Unit
    ): QuickChatTopCardHandles {
        val cardWidthPx = RadialArcLayoutCalculator.computeQuickChatCardWidthPx(screenWidthPx)
        val root = makeCardContainer(context, radiusDp = 16f)

        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 10f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerLabel = TextView(context).apply {
            text = title
            textSize = 11f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(CRIMSON_PRIMARY)
            paint.isFakeBoldText = true
        }
        val dismissBtn = TextView(context).apply {
            text = "×"
            textSize = 16f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 28f)
            minHeight = dp(context, 28f)
            setOnClickListener { onDismiss() }
        }
        topRow.addView(headerLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(dismissBtn)
        col.addView(topRow)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
        }
        val bodyText = TextView(context).apply {
            text = initialBody
            textSize = 12f
            setTextColor(TEXT_PRIMARY)
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(context, 4f), 0, dp(context, 6f))
        }
        scroll.addView(bodyText)
        col.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 165f)
        ))

        val strings = RonovaLocalization.currentStrings(context)
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val speakBtn = makeActionButton(context, strings.speak) {
            onSpeakToggle(bodyText.text.toString())
        }
        val copyBtn = makeActionButton(context, strings.copy) {
            onCopy(bodyText.text.toString())
        }
        actionsRow.addView(speakBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        actionsRow.addView(copyBtn)
        col.addView(actionsRow)

        root.addView(col, FrameLayout.LayoutParams(cardWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT))
        return QuickChatTopCardHandles(
            root = root,
            headerLabel = headerLabel,
            bodyText = bodyText,
            speakButton = speakBtn,
            copyButton = copyBtn
        )
    }

    data class BottomInputBarHandles(
        val root: View,
        val editText: EditText,
        val micButton: TextView,
        val sendButton: TextView,
        val modeChip: TextView?
    )

    fun createFloatingPromptBar(
        context: Context,
        screenWidthPx: Int,
        hintText: String,
        sendLabel: String,
        safetyMode: AgentSafetyMode? = null,
        onToggleSafetyMode: (() -> AgentSafetyMode)? = null,
        onMicToggle: () -> Unit,
        onSend: (String) -> Unit,
        onClose: () -> Unit
    ): BottomInputBarHandles {
        val barWidth = (screenWidthPx * 0.92f).toInt().coerceAtMost(dp(context, 440f))
        val root = makeCardContainer(context, radiusDp = 18f)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 10f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val strings = RonovaLocalization.currentStrings(context)
        var chipView: TextView? = null
        if (safetyMode != null && onToggleSafetyMode != null) {
            var currentMode = safetyMode
            chipView = TextView(context).apply {
                text = "Mode: ${currentMode.label}"
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(dp(context, 9f), dp(context, 4f), dp(context, 9f), dp(context, 4f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = valuePx(context, 10f)
                    setColor(CRIMSON_DARK)
                    setStroke(1, CRIMSON_PRIMARY)
                }
                setOnClickListener {
                    currentMode = onToggleSafetyMode()
                    text = "Mode: ${currentMode.label}"
                }
            }
            header.addView(chipView)
        } else {
            val lbl = TextView(context).apply {
                text = strings.quickInputHeader
                textSize = 11f
                setTextColor(CRIMSON_PRIMARY)
                paint.isFakeBoldText = true
            }
            header.addView(lbl)
        }
        val spacer = View(context)
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 32f)
            minHeight = dp(context, 32f)
            setOnClickListener { onClose() }
        }
        header.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(closeBtn)
        col.addView(header)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 6f), 0, 0)
        }
        val input = EditText(context).apply {
            hint = hintText
            setHintTextColor(TEXT_MUTED)
            setTextColor(TEXT_PRIMARY)
            textSize = 13.5f
            maxLines = 3
            isFocusable = true
            isFocusableInTouchMode = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(context, 10f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 12f)
                setColor(OBSIDIAN_SURFACE)
                setStroke(1, 0xFF33151B.toInt())
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    onSend(text?.toString().orEmpty())
                    true
                } else {
                    false
                }
            }
        }
        val micBtn = makeActionButton(context, strings.miniVoice) { onMicToggle() }
        val sendBtn = makeActionButton(context, sendLabel, isCrimson = true) {
            onSend(input.text?.toString().orEmpty())
        }

        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6f)
        })
        row.addView(micBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        row.addView(sendBtn)
        col.addView(row)

        root.addView(col, FrameLayout.LayoutParams(barWidth, ViewGroup.LayoutParams.WRAP_CONTENT))
        return BottomInputBarHandles(root, input, micBtn, sendBtn, chipView)
    }

    data class TranslationBubbleHandles(
        val root: View,
        val langChip: TextView,
        val originalText: TextView,
        val translatedText: TextView
    )

    fun createTranslationBubble(
        context: Context,
        screenWidthPx: Int,
        sourceSnippet: String,
        targetArabic: Boolean,
        onToggleLanguage: () -> Unit,
        onCopy: (String) -> Unit,
        onSpeak: (String) -> Unit,
        onClose: () -> Unit
    ): TranslationBubbleHandles {
        val strings = RonovaLocalization.currentStrings(context)
        val widthPx = (screenWidthPx * 0.86f).toInt().coerceAtMost(dp(context, 380f))
        val root = makeCardContainer(context, radiusDp = 18f)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 10f))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = strings.screenTranslationTitle
            textSize = 12.5f
            paint.isFakeBoldText = true
            setTextColor(CRIMSON_PRIMARY)
        }
        val langChip = makeActionButton(context, if (targetArabic) "→ Arabic" else "→ English") {
            onToggleLanguage()
        }
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 32f)
            minHeight = dp(context, 32f)
            setOnClickListener { onClose() }
        }
        topRow.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(langChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        topRow.addView(closeBtn)
        col.addView(topRow)

        val originalView = TextView(context).apply {
            text = sourceSnippet.take(260)
            textSize = 11f
            setTextColor(TEXT_MUTED)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(context, 6f), 0, dp(context, 6f))
        }
        col.addView(originalView)

        val scroll = ScrollView(context)
        val translatedView = TextView(context).apply {
            text = "..."
            textSize = 13.5f
            setTextColor(TEXT_PRIMARY)
            setLineSpacing(0f, 1.2f)
        }
        scroll.addView(translatedView)
        col.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 160f)
        ))

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(context, 8f), 0, 0)
        }
        val speakBtn = makeActionButton(context, strings.speak) {
            onSpeak(translatedView.text.toString())
        }
        val copyBtn = makeActionButton(context, strings.copy, isCrimson = true) {
            onCopy(translatedView.text.toString())
        }
        actions.addView(speakBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 8f) })
        actions.addView(copyBtn)
        col.addView(actions)

        root.addView(col, FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT))
        return TranslationBubbleHandles(root, langChip, originalView, translatedView)
    }

    /**
     * Builds Orb 3 Automated Scheduled Tasks two-column notepad (`Start Time (HH:MM)` | `Task Prompt`).
     */
    fun createScheduledTasksNotepad(
        context: Context,
        screenWidthPx: Int,
        tasks: List<FloatingScheduledTask>,
        onUpsertTask: (id: String?, timeHhMm: String, prompt: String) -> Unit,
        onToggleTask: (id: String, enabled: Boolean) -> Unit,
        onDeleteTask: (id: String) -> Unit,
        onClose: () -> Unit
    ): View {
        val widthPx = (screenWidthPx * 0.92f).toInt().coerceAtMost(dp(context, 430f))
        val root = makeCardContainer(context, radiusDp = 18f)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 12f))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val strings = RonovaLocalization.currentStrings(context)
        val title = TextView(context).apply {
            text = strings.scheduledNotepadTitle
            textSize = 13.5f
            paint.isFakeBoldText = true
            setTextColor(CRIMSON_PRIMARY)
        }
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 32f)
            minHeight = dp(context, 32f)
            setOnClickListener { onClose() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)
        col.addView(header)

        // Two-column header
        val tableHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 8f), 0, dp(context, 4f))
        }
        val timeHdr = TextView(context).apply {
            text = "Start Time"
            textSize = 11f
            paint.isFakeBoldText = true
            setTextColor(TEXT_MUTED)
        }
        val promptHdr = TextView(context).apply {
            text = "Task Prompt (Triggers Ronova Agent)"
            textSize = 11f
            paint.isFakeBoldText = true
            setTextColor(TEXT_MUTED)
        }
        tableHeader.addView(timeHdr, LinearLayout.LayoutParams(dp(context, 78f), ViewGroup.LayoutParams.WRAP_CONTENT))
        tableHeader.addView(promptHdr, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(tableHeader)

        val rowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(context)
        scroll.addView(rowsContainer)
        col.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 190f)
        ))

        var editingId: String? = null
        val timeInput = EditText(context).apply {
            hint = "08:30"
            setHintTextColor(TEXT_MUTED)
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
            setPadding(dp(context, 8f), dp(context, 7f), dp(context, 8f), dp(context, 7f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 10f)
                setColor(OBSIDIAN_SURFACE)
                setStroke(1, 0xFF33151B.toInt())
            }
        }
        val promptInput = EditText(context).apply {
            hint = "Task prompt (e.g. Check inbox)"
            setHintTextColor(TEXT_MUTED)
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
            maxLines = 2
            setPadding(dp(context, 8f), dp(context, 7f), dp(context, 8f), dp(context, 7f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 10f)
                setColor(OBSIDIAN_SURFACE)
                setStroke(1, 0xFF33151B.toInt())
            }
        }
        val statusMsg = TextView(context).apply {
            textSize = 11f
            setTextColor(CRIMSON_PRIMARY)
            visibility = View.GONE
        }

        if (tasks.isEmpty()) {
            rowsContainer.addView(TextView(context).apply {
                text = "No scheduled tasks yet. Add Start Time (HH:MM) & Task Prompt below."
                textSize = 12f
                setTextColor(TEXT_MUTED)
                setPadding(dp(context, 4f), dp(context, 14f), dp(context, 4f), dp(context, 14f))
            })
        } else {
            tasks.forEach { task ->
                val rowCard = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(context, 8f), dp(context, 6f), dp(context, 6f), dp(context, 6f))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = valuePx(context, 10f)
                        setColor(OBSIDIAN_SURFACE)
                        setStroke(1, if (task.enabled) 0xFF4F1320.toInt() else 0xFF26262B.toInt())
                    }
                }
                val timeCol = TextView(context).apply {
                    text = task.timeHhMm
                    textSize = 13f
                    paint.isFakeBoldText = true
                    setTextColor(if (task.enabled) CRIMSON_PRIMARY else TEXT_MUTED)
                }
                val promptCol = TextView(context).apply {
                    text = task.prompt
                    textSize = 12f
                    setTextColor(if (task.enabled) TEXT_PRIMARY else TEXT_MUTED)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setOnClickListener {
                        editingId = task.id
                        timeInput.setText(task.timeHhMm)
                        promptInput.setText(task.prompt)
                    }
                }
                val toggle = Switch(context).apply {
                    isChecked = task.enabled
                    setOnCheckedChangeListener { _, checked ->
                        onToggleTask(task.id, checked)
                    }
                }
                val delBtn = TextView(context).apply {
                    text = "🗑"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    minWidth = dp(context, 28f)
                    minHeight = dp(context, 28f)
                    setOnClickListener { onDeleteTask(task.id) }
                }
                rowCard.addView(timeCol, LinearLayout.LayoutParams(dp(context, 62f), ViewGroup.LayoutParams.WRAP_CONTENT))
                rowCard.addView(promptCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(context, 6f)
                })
                rowCard.addView(toggle)
                rowCard.addView(delBtn)

                rowsContainer.addView(rowCard, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(context, 6f) })
            }
        }

        // Editor row
        val editorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 8f), 0, 0)
        }
        val saveBtn = makeActionButton(context, strings.save, isCrimson = true) {
            val cleanTime = FloatingScheduledTask.normalizeTimeHhMm(timeInput.text?.toString().orEmpty())
            val cleanPrompt = promptInput.text?.toString()?.trim().orEmpty()
            if (cleanTime == null) {
                statusMsg.text = "Use HH:MM 24h time (e.g. 08:30 or 21:15)."
                statusMsg.visibility = View.VISIBLE
            } else if (cleanPrompt.isEmpty()) {
                statusMsg.text = "Enter a task prompt."
                statusMsg.visibility = View.VISIBLE
            } else {
                statusMsg.visibility = View.GONE
                val targetEditId = editingId
                editingId = null
                timeInput.setText("")
                promptInput.setText("")
                onUpsertTask(targetEditId, cleanTime, cleanPrompt)
            }
        }
        editorRow.addView(timeInput, LinearLayout.LayoutParams(dp(context, 72f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(context, 6f)
        })
        editorRow.addView(promptInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6f)
        })
        editorRow.addView(saveBtn)
        col.addView(statusMsg)
        col.addView(editorRow)

        root.addView(col, FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT))
        return root
    }

    data class LiveVoicePillHandles(
        val root: View,
        val statusText: TextView,
        val micButton: TextView
    )

    fun createLiveVoicePill(
        context: Context,
        onMicToggle: () -> Unit,
        onClose: () -> Unit
    ): LiveVoicePillHandles {
        val root = makeCardContainer(context, radiusDp = 24f)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 12f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
        }
        val statusText = TextView(context).apply {
            text = "Voice Ready • Tap Mic"
            textSize = 12.5f
            setTextColor(TEXT_PRIMARY)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val micBtn = makeActionButton(context, "Speak", isCrimson = true) { onMicToggle() }
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 30f)
            minHeight = dp(context, 30f)
            setOnClickListener { onClose() }
        }
        row.addView(statusText, LinearLayout.LayoutParams(dp(context, 175f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(context, 8f)
        })
        row.addView(micBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        row.addView(closeBtn)
        root.addView(row)
        return LiveVoicePillHandles(root, statusText, micBtn)
    }

    data class ClipboardPanelHandles(
        val root: View,
        val noteInput: EditText,
        val outputText: TextView
    )

    fun createClipboardMemoryPanel(
        context: Context,
        screenWidthPx: Int,
        initialClipboardText: String,
        onRefreshClipboard: () -> String,
        onSaveMemory: (String) -> Unit,
        onSummarize: (String) -> Unit,
        onExplain: (String) -> Unit,
        onClose: () -> Unit
    ): ClipboardPanelHandles {
        val widthPx = (screenWidthPx * 0.90f).toInt().coerceAtMost(dp(context, 410f))
        val root = makeCardContainer(context, radiusDp = 18f)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 12f))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val strings = RonovaLocalization.currentStrings(context)
        val title = TextView(context).apply {
            text = strings.clipboardMemoryTitle
            textSize = 13f
            paint.isFakeBoldText = true
            setTextColor(CRIMSON_PRIMARY)
        }
        val readClipBtn = makeActionButton(context, "Paste") {}
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 30f)
            minHeight = dp(context, 30f)
            setOnClickListener { onClose() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(readClipBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        header.addView(closeBtn)
        col.addView(header)

        val noteInput = EditText(context).apply {
            setText(initialClipboardText)
            hint = "Clipboard text or quick SilverPlace note..."
            setHintTextColor(TEXT_MUTED)
            setTextColor(TEXT_PRIMARY)
            textSize = 12.5f
            minLines = 3
            maxLines = 5
            setPadding(dp(context, 9f), dp(context, 8f), dp(context, 9f), dp(context, 8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = valuePx(context, 12f)
                setColor(OBSIDIAN_SURFACE)
                setStroke(1, 0xFF33151B.toInt())
            }
        }
        readClipBtn.setOnClickListener {
            val fresh = onRefreshClipboard()
            if (fresh.isNotBlank()) noteInput.setText(fresh)
        }
        col.addView(noteInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 8f) })

        val outputText = TextView(context).apply {
            text = ""
            textSize = 12f
            setTextColor(TEXT_PRIMARY)
            visibility = View.GONE
            setPadding(0, dp(context, 8f), 0, 0)
        }
        val outScroll = ScrollView(context).apply {
            addView(outputText)
        }
        col.addView(outScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 110f)
        ).apply {
            // Shrink when empty
        })

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(context, 8f), 0, 0)
        }
        val saveBtn = makeActionButton(context, "Save Memory", isCrimson = true) {
            onSaveMemory(noteInput.text?.toString().orEmpty())
        }
        val sumBtn = makeActionButton(context, "Summarize") {
            onSummarize(noteInput.text?.toString().orEmpty())
        }
        val explainBtn = makeActionButton(context, "Explain") {
            onExplain(noteInput.text?.toString().orEmpty())
        }
        btnRow.addView(sumBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        btnRow.addView(explainBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        btnRow.addView(saveBtn)
        col.addView(btnRow)

        root.addView(col, FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT))
        return ClipboardPanelHandles(root, noteInput, outputText)
    }

    data class StatusPerchCardHandles(
        val root: View,
        val statusText: TextView,
        val dotView: View
    )

    fun createStatusPerchCard(
        context: Context,
        modeLabel: String,
        onPerchToEdge: () -> Unit,
        onHideOverlay: () -> Unit,
        onClose: () -> Unit
    ): StatusPerchCardHandles {
        val root = makeCardContainer(context, radiusDp = 18f)
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 12f))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dotView = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(TEXT_MUTED)
            }
        }
        val statusText = TextView(context).apply {
            text = "Checking ronova-server..."
            textSize = 12.5f
            paint.isFakeBoldText = true
            setTextColor(TEXT_PRIMARY)
        }
        val closeBtn = TextView(context).apply {
            text = "×"
            textSize = 18f
            setTextColor(TEXT_MUTED)
            gravity = Gravity.CENTER
            minWidth = dp(context, 28f)
            minHeight = dp(context, 28f)
            setOnClickListener { onClose() }
        }
        header.addView(dotView, LinearLayout.LayoutParams(dp(context, 10f), dp(context, 10f)).apply {
            marginEnd = dp(context, 8f)
        })
        header.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn)
        col.addView(header)

        val modeView = TextView(context).apply {
            text = "Mode: $modeLabel"
            textSize = 11f
            setTextColor(TEXT_MUTED)
            setPadding(0, dp(context, 4f), 0, dp(context, 8f))
        }
        col.addView(modeView)

        val strings = RonovaLocalization.currentStrings(context)
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val perchBtn = makeActionButton(context, strings.statusPerchToEdge, isCrimson = true) { onPerchToEdge() }
        val stopSvcBtn = makeActionButton(context, strings.statusTurnOff) { onHideOverlay() }
        actions.addView(stopSvcBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6f) })
        actions.addView(perchBtn)
        col.addView(actions)

        root.addView(col, FrameLayout.LayoutParams(dp(context, 240f), ViewGroup.LayoutParams.WRAP_CONTENT))
        return StatusPerchCardHandles(root, statusText, dotView)
    }

    private fun valuePx(context: Context, dpVal: Float): Float =
        dpVal * context.resources.displayMetrics.density
}
