// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.droidance.R
import com.droidance.ui.overlay.RuntimeIslandStyle
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class WakeWordOverlayView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private val statusDot = View(context)
    private val statusText = TextView(context)
    private val wave = WakeMicBarsView(context)
    private val processingSpinner = ProgressBar(context).apply {
        isIndeterminate = true
        visibility = GONE
        progressTintList = ColorStateList.valueOf(AMBER_SOLID)
    }
    private val caption = TextView(context)
    private val editor = EditText(context)
    private val feedbackLine = TextView(context)
    private val countdown = ProgressBar(
        context, null, android.R.attr.progressBarStyleHorizontal
    ).apply {
        max = 1000
        visibility = GONE
        isIndeterminate = false
        progressTintList = ColorStateList.valueOf(RuntimeIslandStyle.AMBER)
        progressBackgroundTintList = ColorStateList.valueOf(0x22FFFFFF)
    }
    private val buttonRow = LinearLayout(context)
    private val cancelButton = actionButton(R.string.wake_word_action_cancel, primary = false)
    private val retryButton = actionButton(R.string.wake_word_action_retry, primary = false)
    private val editButton = actionButton(R.string.wake_word_action_edit, primary = false)
    private val sendButton = actionButton(R.string.wake_word_action_send, primary = true)
    private val stopTaskButton = actionButton(R.string.wake_word_action_stop_task, primary = false)
    private val editCancelButton = actionButton(R.string.wake_word_action_cancel, primary = false)
    private val editDoneButton = actionButton(R.string.wake_word_action_done, primary = true)

    private var state = WakeWordUiState()
    private var editing = false
    var actions: WakeWordActions? = null
    var onEditModeChanged: ((Boolean) -> Unit)? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = RuntimeIslandStyle.ObsidianSurfaceDrawable(density, radiusDp = 20f)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(20).toFloat())
            }
        }
        elevation = dp(10).toFloat()
        filterTouchesWhenObscured = true
        setPadding(dp(14), dp(12), dp(14), dp(10))

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(RuntimeIslandStyle.AMBER)
        }
        header.addView(statusDot, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        statusText.apply {
            setTextColor(RuntimeIslandStyle.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = 13.5f
            letterSpacing = 0f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(statusText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        wave.updateActive(false)
        header.addView(wave, LayoutParams(dp(32), dp(20)).apply { marginStart = dp(6) })
        header.addView(processingSpinner, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(6) })
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        caption.apply {
            setTextColor(RuntimeIslandStyle.TEXT_PRIMARY)
            textSize = 15.5f
            letterSpacing = 0f
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(4), 0, dp(2))
        }
        addView(caption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        editor.apply {
            visibility = GONE
            setTextColor(RuntimeIslandStyle.TEXT_PRIMARY)
            setHintTextColor(RuntimeIslandStyle.TEXT_MUTED)
            hint = context.getString(R.string.wake_word_caption_placeholder)
            textSize = 15.5f
            letterSpacing = 0f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            maxLines = 4
            minLines = 1
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0x22FFFFFF)
                setStroke(maxOf(1, dp(1) / 2), 0x44FFFFFF)
            }
            setOnEditorActionListener { _, actionId, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEND || enter) {
                    finishEdit()
                    true
                } else false
            }
        }
        addView(editor, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(2)
        })

        feedbackLine.apply {
            setTextColor(RuntimeIslandStyle.TEXT_SECONDARY)
            textSize = 12.5f
            letterSpacing = 0f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1).toFloat(), 1f)
            visibility = GONE
        }
        addView(feedbackLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(countdown, LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply {
            topMargin = dp(6)
        })

        buttonRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        listOf(
            cancelButton, retryButton, editButton, sendButton, stopTaskButton,
            editCancelButton, editDoneButton
        ).forEach { button ->
            buttonRow.addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, dp(38)).apply {
                marginStart = dp(6)
            })
        }
        addView(buttonRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        cancelButton.setOnClickListener { actions?.cancel() }
        retryButton.setOnClickListener { actions?.retry() }
        editButton.setOnClickListener { enterEdit() }
        sendButton.setOnClickListener { actions?.send() }
        stopTaskButton.setOnClickListener { actions?.stopTask() }
        editCancelButton.setOnClickListener { exitEdit(notify = true) }
        editDoneButton.setOnClickListener { finishEdit() }
        bind(state)
    }

    fun bind(newState: WakeWordUiState) {
        state = newState
        if (editing && newState.phase !in setOf(WakeWordPhase.LISTENING, WakeWordPhase.CONFIRMING)) {
            editing = false
            hideKeyboard()
            onEditModeChanged?.invoke(false)
        }
        statusText.text = wakeWordPhaseTitle(context, newState)
        (statusDot.background as? GradientDrawable)?.setColor(dotColor(newState.phase))
        val listening = newState.phase == WakeWordPhase.LISTENING && !editing
        wave.visibility = if (listening) VISIBLE else GONE
        wave.updateActive(listening)
        wave.setBarColor(if (newState.speaking) AMBER_SOLID else CYAN_SOLID)
        processingSpinner.visibility = if (newState.phase == WakeWordPhase.PROCESSING) VISIBLE else GONE

        if (editing) {
            caption.visibility = GONE
            editor.visibility = VISIBLE
            countdown.visibility = GONE
            val waiting = context.getString(R.string.wake_word_waiting_edit)
            feedbackLine.text = waiting
            feedbackLine.setTextColor(RuntimeIslandStyle.TEXT_SECONDARY)
            feedbackLine.visibility = VISIBLE
        } else {
            editor.visibility = GONE
            caption.visibility = VISIBLE
            renderCaption(newState)
            val status = wakeWordStatusLine(context, newState)
            if (status.isNullOrBlank()) {
                feedbackLine.visibility = GONE
            } else {
                feedbackLine.text = status
                feedbackLine.visibility = VISIBLE
                feedbackLine.setTextColor(
                    when {
                        newState.phase == WakeWordPhase.ERROR -> ERROR_COLOR
                        newState.feedback?.kind in setOf(
                            WakeEditKind.REPLACED,
                            WakeEditKind.REMOVED_LAST,
                            WakeEditKind.EDITED
                        ) -> RuntimeIslandStyle.AMBER
                        newState.phase == WakeWordPhase.COMPLETED -> SUCCESS_COLOR
                        else -> RuntimeIslandStyle.TEXT_SECONDARY
                    }
                )
            }
            if (newState.phase == WakeWordPhase.CONFIRMING && newState.countdownFraction != null) {
                countdown.visibility = VISIBLE
                countdown.progress = (newState.countdownFraction.coerceIn(0f, 1f) * 1000f).roundToInt()
            } else {
                countdown.visibility = GONE
            }
        }

        val sessionButtons = !editing && newState.phase in setOf(
            WakeWordPhase.LISTENING, WakeWordPhase.CONFIRMING
        )
        cancelButton.visibility = if (sessionButtons) VISIBLE else GONE
        retryButton.visibility = if (sessionButtons) VISIBLE else GONE
        sendButton.visibility = if (sessionButtons) VISIBLE else GONE
        editButton.visibility = if (
            sessionButtons && newState.phase == WakeWordPhase.CONFIRMING && !newState.waitingForEdit
        ) VISIBLE else GONE
        sendButton.isEnabled = newState.hasText
        sendButton.alpha = if (newState.hasText) 1f else 0.38f
        editCancelButton.visibility = if (editing) VISIBLE else GONE
        editDoneButton.visibility = if (editing) VISIBLE else GONE
        stopTaskButton.visibility = if (
            !editing && newState.phase == WakeWordPhase.PROCESSING
        ) VISIBLE else GONE
        buttonRow.visibility = if (
            cancelButton.visibility == VISIBLE || retryButton.visibility == VISIBLE ||
                editButton.visibility == VISIBLE || sendButton.visibility == VISIBLE ||
                stopTaskButton.visibility == VISIBLE ||
                editCancelButton.visibility == VISIBLE || editDoneButton.visibility == VISIBLE
        ) VISIBLE else GONE
    }

    fun focusEditor() {
        if (!editing) return
        editor.requestFocus()
        editor.setSelection(editor.text.length)
        post {
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun clearEditorFocus() {
        editor.clearFocus()
    }

    private fun enterEdit() {
        if (editing) return
        editing = true
        editor.setText(state.displayText)
        editor.setSelection(editor.text.length)
        actions?.beginEdit()
        onEditModeChanged?.invoke(true)
        bind(state)
    }

    private fun finishEdit() {
        if (!editing) return
        val text = editor.text?.toString().orEmpty().trim()
        editing = false
        hideKeyboard()
        onEditModeChanged?.invoke(false)
        actions?.commitEdit(text)
        bind(state)
    }

    private fun exitEdit(notify: Boolean) {
        if (!editing) return
        editing = false
        hideKeyboard()
        onEditModeChanged?.invoke(false)
        if (notify) actions?.cancelEdit()
        bind(state)
    }

    private fun hideKeyboard() {
        editor.clearFocus()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(editor.windowToken, 0)
    }

    private fun renderCaption(current: WakeWordUiState) {
        var stable = current.stableText.trim()
        var interim = current.interimText.trim()
        val originalStableLength = stable.length
        var droppedFromStable = 0
        var combinedLength = stable.length +
            (if (stable.isNotEmpty() && interim.isNotEmpty()) 1 else 0) + interim.length
        if (combinedLength > MAX_CAPTION_CHARS) {
            val excess = combinedLength - MAX_CAPTION_CHARS
            val dropStable = min(excess, stable.length)
            if (dropStable > 0) {
                stable = stable.substring(dropStable)
                droppedFromStable = dropStable
                combinedLength -= dropStable
            }
            if (combinedLength > MAX_CAPTION_CHARS && interim.isNotEmpty()) {
                val dropInterim = min(combinedLength - MAX_CAPTION_CHARS, interim.length)
                interim = interim.substring(dropInterim)
            }
        }
        if (stable.isEmpty() && interim.isEmpty()) {
            caption.text = context.getString(R.string.wake_word_caption_placeholder)
            caption.setTextColor(RuntimeIslandStyle.TEXT_MUTED)
            caption.typeface = Typeface.DEFAULT
            return
        }
        caption.setTextColor(RuntimeIslandStyle.TEXT_PRIMARY)
        caption.typeface = Typeface.DEFAULT
        val builder = SpannableStringBuilder()
        if (droppedFromStable > 0) builder.append("…")
        val stableStart = builder.length
        builder.append(stable)
        if (stable.isNotEmpty() && interim.isNotEmpty()) builder.append(" ")
        val interimStart = builder.length
        builder.append(interim)
        if (interim.isNotEmpty()) {
            builder.setSpan(
                ForegroundColorSpan(RuntimeIslandStyle.TEXT_SECONDARY),
                interimStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            builder.setSpan(
                StyleSpan(Typeface.ITALIC),
                interimStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        current.highlight?.let { highlight ->
            val start = highlight.start - droppedFromStable
            val end = highlight.endExclusive - droppedFromStable
            if (end > 0 && start < originalStableLength - droppedFromStable && stableStart + end > stableStart) {
                val s = stableStart + start.coerceAtLeast(0)
                val e = stableStart + end.coerceAtMost(stable.length)
                if (e > s && e <= builder.length && s >= stableStart) {
                    builder.setSpan(
                        BackgroundColorSpan(0x66FFB340),
                        s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    builder.setSpan(
                        ForegroundColorSpan(RuntimeIslandStyle.TEXT_PRIMARY),
                        s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    builder.setSpan(
                        StyleSpan(Typeface.BOLD),
                        s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        }
        caption.text = builder
        caption.setTextColor(RuntimeIslandStyle.TEXT_PRIMARY)
    }

    private fun actionButton(labelRes: Int, primary: Boolean): TextView = TextView(context).apply {
        text = context.getString(labelRes)
        gravity = Gravity.CENTER
        minHeight = dp(38)
        minWidth = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        textSize = 13f
        letterSpacing = 0f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) RuntimeIslandStyle.OBSIDIAN_MID else RuntimeIslandStyle.TEXT_PRIMARY)
        background = GradientDrawable().apply {
            cornerRadius = dp(19).toFloat()
            setColor(if (primary) RuntimeIslandStyle.AMBER else RuntimeIslandStyle.CHIP_NEUTRAL)
        }
        isClickable = true
        isFocusable = true
        filterTouchesWhenObscured = true
    }

    private fun dotColor(phase: WakeWordPhase): Int = when (phase) {
        WakeWordPhase.LISTENING -> AMBER_SOLID
        WakeWordPhase.CONFIRMING -> CYAN_SOLID
        WakeWordPhase.PROCESSING -> RuntimeIslandStyle.AMBER
        WakeWordPhase.COMPLETED -> SUCCESS_COLOR
        WakeWordPhase.ERROR -> ERROR_COLOR
        WakeWordPhase.CANCELLED -> RuntimeIslandStyle.TEXT_MUTED
    }

    private class WakeMicBarsView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CYAN_SOLID
            style = Paint.Style.FILL
        }
        private var active = false
        private var startedAt = 0L
        private val frame = object : Runnable {
            override fun run() {
                if (!active || !isAttachedToWindow) return
                invalidate()
                postOnAnimation(this)
            }
        }

        fun updateActive(value: Boolean) {
            if (active == value) return
            active = value
            removeCallbacks(frame)
            if (active) {
                startedAt = System.currentTimeMillis()
                postOnAnimation(frame)
            } else invalidate()
        }

        fun setBarColor(color: Int) {
            if (paint.color == color) return
            paint.color = color
            if (!active) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bars = 4
            val gap = 2.2f * density
            val barWidth = (width - gap * (bars - 1)) / bars
            val centerY = height / 2f
            val t = (System.currentTimeMillis() - startedAt) / 170f
            for (index in 0 until bars) {
                val phase = index * 0.85f
                val level = if (active) {
                    0.30f + 0.70f * abs(sin(t + phase))
                } else {
                    0.28f
                }
                val barHeight = maxOf(2.2f * density, height * level)
                val left = index * (barWidth + gap)
                val right = left + barWidth
                canvas.drawRoundRect(
                    left, centerY - barHeight / 2f, right, centerY + barHeight / 2f,
                    barWidth / 2f, barWidth / 2f, paint
                )
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(frame)
            super.onDetachedFromWindow()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (active) postOnAnimation(frame)
        }
    }

    companion object {
        private const val MAX_CAPTION_CHARS = 260
        private const val AMBER_SOLID = 0xFFFFB340.toInt()
        private const val CYAN_SOLID = 0xFF5AC8FA.toInt()
        private const val SUCCESS_COLOR = 0xFF5ED88A.toInt()
        private const val ERROR_COLOR = 0xFFFF5A50.toInt()
    }
}
