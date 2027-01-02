// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import com.droidance.R
import java.util.Locale

enum class WakeWordPhase {
    LISTENING,
    CONFIRMING,
    PROCESSING,
    COMPLETED,
    ERROR,
    CANCELLED
}

enum class WakeWordFailure {
    NO_SPEECH,
    RECOGNIZER_UNAVAILABLE,
    REQUEST_FAILED
}

data class WakeWordUiState(
    val phase: WakeWordPhase = WakeWordPhase.LISTENING,
    val stableText: String = "",
    val interimText: String = "",
    val highlight: WakeTextHighlight? = null,
    val feedback: WakeEditFeedback? = null,
    val countdownMs: Long? = null,
    val countdownFraction: Float? = null,
    val speaking: Boolean = false,
    val failure: WakeWordFailure? = null,
    val detailText: String? = null,
    val waitingForEdit: Boolean = false,
    val continuous: Boolean = false
) {
    val hasText: Boolean get() = stableText.isNotBlank() || interimText.isNotBlank()

    val displayText: String
        get() = listOf(stableText.trim(), interimText.trim())
            .filter(String::isNotBlank)
            .joinToString(" ")
}

interface WakeWordActions {
    fun cancel()
    fun retry()
    fun send()
    fun beginEdit()
    fun commitEdit(text: String)
    fun cancelEdit()
    fun stopTask()
}

object NoopWakeWordActions : WakeWordActions {
    override fun cancel() = Unit
    override fun retry() = Unit
    override fun send() = Unit
    override fun beginEdit() = Unit
    override fun commitEdit(text: String) = Unit
    override fun cancelEdit() = Unit
    override fun stopTask() = Unit
}

internal fun wakeWordPhaseTitle(context: Context, state: WakeWordUiState): String =
    context.getString(
        when (state.phase) {
            WakeWordPhase.LISTENING -> R.string.wake_word_phase_listening_title
            WakeWordPhase.CONFIRMING -> R.string.wake_word_phase_confirming_title
            WakeWordPhase.PROCESSING -> R.string.wake_word_phase_processing_title
            WakeWordPhase.COMPLETED -> R.string.wake_word_phase_completed_title
            WakeWordPhase.ERROR -> R.string.wake_word_phase_error_title
            WakeWordPhase.CANCELLED -> R.string.wake_word_phase_cancelled_title
        }
    )

internal fun wakeWordStatusLine(context: Context, state: WakeWordUiState): String? {
    return when (state.phase) {
        WakeWordPhase.LISTENING -> state.feedback?.let { wakeEditFeedbackText(context, it) }
            ?: if (state.hasText) null else context.getString(
                if (state.continuous) R.string.wake_word_continuous_hint
                else R.string.wake_word_listening_hint
            )
        WakeWordPhase.CONFIRMING -> when {
            state.waitingForEdit -> context.getString(R.string.wake_word_waiting_edit)
            state.countdownMs != null -> context.getString(
                R.string.wake_word_confirm_countdown,
                String.format(Locale.US, "%.1f", state.countdownMs.coerceAtLeast(0L) / 1000.0)
            )
            else -> context.getString(R.string.wake_word_confirm_manual)
        }
        WakeWordPhase.PROCESSING -> null
        WakeWordPhase.COMPLETED -> state.detailText?.takeIf(String::isNotBlank)
        WakeWordPhase.ERROR -> state.detailText?.takeIf(String::isNotBlank)
            ?: context.getString(
                when (state.failure) {
                    WakeWordFailure.RECOGNIZER_UNAVAILABLE -> R.string.wake_word_error_recognizer
                    WakeWordFailure.REQUEST_FAILED -> R.string.wake_word_error_request_failed
                    else -> R.string.wake_word_error_no_speech
                }
            )
        WakeWordPhase.CANCELLED -> state.detailText?.takeIf(String::isNotBlank)
            ?: context.getString(R.string.wake_word_cancelled_detail)
    }
}

internal fun wakeWordNotificationBody(context: Context, state: WakeWordUiState): String {
    val text = state.displayText
    return when (state.phase) {
        WakeWordPhase.PROCESSING -> context.getString(
            R.string.wake_word_body_processing,
            text.ifBlank { context.getString(R.string.wake_word_phase_processing_title) }
        )
        WakeWordPhase.COMPLETED -> state.detailText?.takeIf(String::isNotBlank)
            ?: text.ifBlank { context.getString(R.string.wake_word_body_completed_fallback) }
        WakeWordPhase.ERROR, WakeWordPhase.CANCELLED ->
            wakeWordStatusLine(context, state).orEmpty()
        WakeWordPhase.CONFIRMING, WakeWordPhase.LISTENING -> buildList {
            if (text.isNotBlank()) add(text)
            wakeWordStatusLine(context, state)?.takeIf(String::isNotBlank)?.let(::add)
        }.joinToString("\n").ifBlank { context.getString(R.string.wake_word_listening_hint) }
    }
}

internal fun wakeEditFeedbackText(context: Context, feedback: WakeEditFeedback): String? {
    return when (feedback.kind) {
        WakeEditKind.REPLACED ->
            if (!feedback.before.isNullOrBlank() && !feedback.after.isNullOrBlank()) {
                context.getString(R.string.wake_word_edit_replaced, feedback.before, feedback.after)
            } else {
                context.getString(R.string.wake_word_edit_replaced_generic)
            }
        WakeEditKind.REMOVED_LAST ->
            feedback.before?.takeIf(String::isNotBlank)?.let {
                context.getString(R.string.wake_word_edit_removed, it)
            } ?: context.getString(R.string.wake_word_edit_removed_generic)
        WakeEditKind.CLEARED -> context.getString(R.string.wake_word_edit_cleared)
        WakeEditKind.AWAITING_CORRECTION -> context.getString(R.string.wake_word_edit_awaiting)
        WakeEditKind.NO_MATCH ->
            if (feedback.detail == "empty") {
                context.getString(R.string.wake_word_edit_nothing_to_undo)
            } else {
                feedback.before?.takeIf(String::isNotBlank)?.let {
                    context.getString(R.string.wake_word_edit_no_match, it)
                } ?: context.getString(R.string.wake_word_edit_nothing_to_undo)
            }
        WakeEditKind.EDITED -> context.getString(R.string.wake_word_edit_edited)
        WakeEditKind.CANCELLED -> context.getString(R.string.wake_word_cancelled_detail)
    }
}
