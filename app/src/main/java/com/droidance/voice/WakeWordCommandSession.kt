// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface WakeCommandOutcome {
    data class Submitted(val text: String) : WakeCommandOutcome
    data class Cancelled(val detail: String? = null) : WakeCommandOutcome
    data class Timeout(val hadSpeech: Boolean) : WakeCommandOutcome
    data class Failed(val failure: WakeWordFailure) : WakeCommandOutcome
}

private sealed interface CommandEvent {
    data class Partial(val text: String) : CommandEvent
    data class Final(val text: String) : CommandEvent
    data class Speech(val active: Boolean) : CommandEvent
    data class Failed(val failure: WakeWordFailure) : CommandEvent
    data object Ready : CommandEvent
    data object CaptureEnded : CommandEvent
    data object Cancel : CommandEvent
    data object Retry : CommandEvent
    data object Send : CommandEvent
    data object BeginEdit : CommandEvent
    data object CancelEdit : CommandEvent
    data class CommitEdit(val text: String) : CommandEvent
}

/**
 * Runs one wake-word command capture with live captions, local voice editing and a
 * configurable send confirmation window. Capture remains open during confirmation so the
 * user can keep correcting; starting a new edit cancels the countdown immediately.
 */
internal suspend fun runWakeCommandSession(
    context: Context,
    voiceSettings: VoiceSettings,
    wakeSettings: WakeWordSettings,
    continuous: Boolean = false,
    onState: (WakeWordUiState, WakeWordActions) -> Unit
): WakeCommandOutcome = coroutineScope {
    val events = Channel<CommandEvent>(Channel.UNLIMITED)
    val stop = AtomicBoolean(false)
    var captureJob: Job? = launchCapture(context, voiceSettings, events, stop)
    val actions = object : WakeWordActions {
        override fun cancel() { events.trySend(CommandEvent.Cancel) }
        override fun retry() { events.trySend(CommandEvent.Retry) }
        override fun send() { events.trySend(CommandEvent.Send) }
        override fun beginEdit() { events.trySend(CommandEvent.BeginEdit) }
        override fun commitEdit(text: String) { events.trySend(CommandEvent.CommitEdit(text)) }
        override fun cancelEdit() { events.trySend(CommandEvent.CancelEdit) }
        override fun stopTask() = Unit
    }

    var draft = WakeTranscriptDraft()
    var interim = ""
    var phase = WakeWordPhase.LISTENING
    var speaking = false
    var editing = false
    var everHadSpeech = false
    var startedAt = now()
    var lastActivity = startedAt
    var confirmDeadline: Long? = null
    var confirmDuration = 0L
    var lastCountdownEmit = 0L
    var outcome: WakeCommandOutcome? = null

    fun snapshot(): WakeWordUiState {
        val remaining = confirmDeadline?.let { (it - now()).coerceAtLeast(0L) }
        val fraction = if (remaining != null && confirmDuration > 0L) {
            (remaining.toFloat() / confirmDuration.toFloat()).coerceIn(0f, 1f)
        } else null
        return WakeWordUiState(
            phase = phase,
            stableText = draft.text,
            interimText = interim,
            highlight = draft.highlight,
            feedback = draft.feedback,
            countdownMs = if (phase == WakeWordPhase.CONFIRMING) remaining else null,
            countdownFraction = if (phase == WakeWordPhase.CONFIRMING) fraction else null,
            speaking = speaking,
            waitingForEdit = editing,
            continuous = continuous
        )
    }

    fun emit() = onState(snapshot(), actions)

    suspend fun pauseCapture() {
        stop.set(true)
        captureJob?.cancelAndJoin()
        captureJob = null
        while (events.tryReceive().isSuccess) Unit
    }

    suspend fun restartCapture() {
        pauseCapture()
        stop.set(false)
        captureJob = launchCapture(context, voiceSettings, events, stop)
        emit()
    }

    suspend fun stopCapture() {
        stop.set(true)
        captureJob?.cancelAndJoin()
        captureJob = null
    }

    fun beginConfirm() {
        phase = WakeWordPhase.CONFIRMING
        when (wakeSettings.sendMode) {
            WakeSendMode.AUTO -> {
                outcome = WakeCommandOutcome.Submitted(draft.text)
            }
            WakeSendMode.CONFIRM -> {
                confirmDuration = CONFIRM_WINDOW_MS
                confirmDeadline = now() + CONFIRM_WINDOW_MS
                lastCountdownEmit = now()
            }
            WakeSendMode.MANUAL -> {
                confirmDuration = 0L
                confirmDeadline = null
            }
        }
        emit()
    }

    fun resumeListeningFromConfirm() {
        if (phase == WakeWordPhase.CONFIRMING) {
            phase = WakeWordPhase.LISTENING
            confirmDeadline = null
            confirmDuration = 0L
        }
    }

    emit()
    try {
        while (outcome == null && currentCoroutineContext().isActive) {
            val event = withTimeoutOrNull(TICK_MS) { events.receive() }
            if (event != null && !editing) {
                when (event) {
                    is CommandEvent.Partial -> {
                        val text = event.text.trim()
                        if (text.isNotEmpty()) {
                            resumeListeningFromConfirm()
                            interim = text.take(MAX_INTERIM_CHARS)
                            speaking = true
                            everHadSpeech = true
                            lastActivity = now()
                            emit()
                        }
                    }
                    is CommandEvent.Final -> {
                        val segment = event.text.trim()
                        if (segment.isNotEmpty()) {
                            resumeListeningFromConfirm()
                            interim = ""
                            speaking = false
                            everHadSpeech = true
                            lastActivity = now()
                            val update = WakeTranscriptEditor.acceptSegment(draft, segment)
                            draft = update.draft
                            when (update.action) {
                                WakeDraftAction.CANCEL -> {
                                    draft = WakeTranscriptEditor.clear(draft, WakeEditKind.CANCELLED)
                                    outcome = WakeCommandOutcome.Cancelled()
                                    emit()
                                }
                                WakeDraftAction.RESTART -> {
                                    phase = WakeWordPhase.LISTENING
                                    confirmDeadline = null
                                    startedAt = now()
                                    lastActivity = now()
                                    emit()
                                }
                                WakeDraftAction.SEND -> {
                                    if (draft.text.isNotBlank()) {
                                        outcome = WakeCommandOutcome.Submitted(draft.text)
                                    } else {
                                        draft = draft.copy(feedback = WakeEditFeedback(WakeEditKind.NO_MATCH, detail = "empty"))
                                    }
                                    emit()
                                }
                                WakeDraftAction.NONE -> emit()
                            }
                        }
                    }
                    is CommandEvent.Speech -> {
                        if (event.active) {
                            resumeListeningFromConfirm()
                            speaking = true
                            everHadSpeech = true
                            lastActivity = now()
                            emit()
                        } else if (speaking) {
                            speaking = false
                            lastActivity = now()
                            emit()
                        }
                    }
                    is CommandEvent.Failed -> {
                        outcome = WakeCommandOutcome.Failed(event.failure)
                    }
                    CommandEvent.Ready -> Unit
                    CommandEvent.CaptureEnded -> {
                        if (!stop.get() && outcome == null) {
                            outcome = WakeCommandOutcome.Failed(WakeWordFailure.RECOGNIZER_UNAVAILABLE)
                        }
                    }
                    CommandEvent.Cancel -> {
                        draft = WakeTranscriptEditor.clear(draft, WakeEditKind.CANCELLED)
                        outcome = WakeCommandOutcome.Cancelled()
                        emit()
                    }
                    CommandEvent.Retry -> {
                        draft = WakeTranscriptEditor.clear(draft, WakeEditKind.CLEARED)
                        interim = ""
                        speaking = false
                        phase = WakeWordPhase.LISTENING
                        confirmDeadline = null
                        startedAt = now()
                        lastActivity = now()
                        if (captureJob == null) restartCapture() else emit()
                    }
                    CommandEvent.Send -> {
                        val text = listOf(draft.text, interim.trim())
                            .filter(String::isNotBlank).joinToString(" ")
                        if (text.isNotBlank()) {
                            outcome = WakeCommandOutcome.Submitted(text)
                        } else {
                            draft = draft.copy(feedback = WakeEditFeedback(WakeEditKind.NO_MATCH, detail = "empty"))
                            emit()
                        }
                    }
                    CommandEvent.BeginEdit -> {
                        if (!editing && phase != WakeWordPhase.PROCESSING) {
                            editing = true
                            confirmDeadline = null
                            pauseCapture()
                            emit()
                        }
                    }
                    CommandEvent.CancelEdit -> {
                        if (editing) {
                            editing = false
                            phase = WakeWordPhase.LISTENING
                            confirmDeadline = null
                            startedAt = now()
                            lastActivity = now()
                            restartCapture()
                        }
                    }
                    is CommandEvent.CommitEdit -> {
                        if (editing) {
                            editing = false
                            val edited = WakeTranscriptEditor.acceptEditedText(draft, event.text)
                            draft = if (edited.isEmpty) {
                                WakeTranscriptDraft(feedback = WakeEditFeedback(WakeEditKind.CLEARED))
                            } else edited
                            interim = ""
                            speaking = false
                            phase = WakeWordPhase.LISTENING
                            confirmDeadline = null
                            startedAt = now()
                            lastActivity = now()
                            restartCapture()
                        }
                    }
                }
            }

            if (outcome == null && !editing) {
                val current = now()
                when (phase) {
                    WakeWordPhase.LISTENING -> {
                        if (!draft.isEmpty && interim.isBlank() && !speaking &&
                            current - lastActivity >= END_SILENCE_MS
                        ) {
                            beginConfirm()
                        } else if (draft.isEmpty && interim.isBlank() && !speaking &&
                            current - lastActivity >= if (continuous) FOLLOW_UP_NO_SPEECH_TIMEOUT_MS
                            else NO_SPEECH_TIMEOUT_MS
                        ) {
                            outcome = WakeCommandOutcome.Timeout(everHadSpeech)
                        }
                    }
                    WakeWordPhase.CONFIRMING -> {
                        val deadline = confirmDeadline
                        if (deadline != null) {
                            if (current >= deadline) {
                                outcome = WakeCommandOutcome.Submitted(draft.text)
                            } else if (current - lastCountdownEmit >= COUNTDOWN_UPDATE_MS) {
                                lastCountdownEmit = current
                                emit()
                            }
                        }
                    }
                    else -> Unit
                }
                if (outcome == null && current - startedAt >= MAX_SESSION_MS) {
                    when {
                        draft.text.isBlank() -> outcome = WakeCommandOutcome.Timeout(everHadSpeech)
                        wakeSettings.sendMode == WakeSendMode.MANUAL -> {
                            phase = WakeWordPhase.CONFIRMING
                            confirmDeadline = null
                            if (captureJob != null) {
                                pauseCapture()
                                emit()
                            }
                            startedAt = now()
                        }
                        else -> outcome = WakeCommandOutcome.Submitted(draft.text)
                    }
                }
            }
        }
    } finally {
        stopCapture()
    }
    outcome ?: WakeCommandOutcome.Timeout(everHadSpeech)
}

private fun launchCapture(
    context: Context,
    voiceSettings: VoiceSettings,
    events: Channel<CommandEvent>,
    stop: AtomicBoolean
): Job = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
    try {
        listenSpeech(
            context = context,
            settings = voiceSettings,
            partial = { draft ->
                if (!stop.get()) events.trySend(CommandEvent.Partial(draft))
            },
            finalText = { transcript ->
                if (!stop.get()) events.trySend(CommandEvent.Final(transcript))
            },
            ready = { events.trySend(CommandEvent.Ready) },
            onSpeech = { events.trySend(CommandEvent.Speech(true)) },
            visible = { !stop.get() },
            live = true,
            onQuiet = { events.trySend(CommandEvent.Speech(false)) },
            onEmpty = {},
            onDropped = {
                if (!stop.get()) events.trySend(CommandEvent.Failed(WakeWordFailure.RECOGNIZER_UNAVAILABLE))
            }
        )
        if (!stop.get()) events.trySend(CommandEvent.CaptureEnded)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        if (!stop.get()) events.trySend(CommandEvent.Failed(WakeWordFailure.RECOGNIZER_UNAVAILABLE))
    }
}

private fun now(): Long = android.os.SystemClock.elapsedRealtime()

private const val TICK_MS = 55L
private const val END_SILENCE_MS = 300L
private const val NO_SPEECH_TIMEOUT_MS = 4_500L
private const val FOLLOW_UP_NO_SPEECH_TIMEOUT_MS = 6_000L
private const val MAX_SESSION_MS = 32_000L
private const val CONFIRM_WINDOW_MS = 1_500L
private const val COUNTDOWN_UPDATE_MS = 90L
private const val MAX_INTERIM_CHARS = 4_000
