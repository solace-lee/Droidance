// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.droidance.MainActivity
import com.droidance.R

/**
 * Routes transient wake-session state to either the overlay card (when allowed) or a
 * heads-up notification. All public methods are safe to call from any thread and preserve order.
 */
internal class WakeWordFeedbackPresenter(context: Context) {
    private enum class Mode { NONE, OVERLAY, NOTIFICATION }

    private val app = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val overlay = WakeWordOverlayWindow(app)
    private val notifications: NotificationManager? =
        app.getSystemService(NotificationManager::class.java)
    private var mode = Mode.NONE
    private var lastNotificationAt = 0L
    private var lastNotificationTitle = ""
    private var lastNotificationBody = ""

    init {
        ensureChannel()
    }

    fun show(state: WakeWordUiState, actions: WakeWordActions, settings: WakeWordSettings) =
        main {
            if (!settings.captionsEnabled) {
                hideLocked()
                return@main
            }
            if (overlay.show(state, actions)) {
                mode = Mode.OVERLAY
                cancelFeedbackNotification()
                overlay.update(state)
            } else {
                mode = Mode.NOTIFICATION
                overlay.hide()
                updateNotificationLocked(state, force = true)
            }
        }

    fun update(state: WakeWordUiState) = main {
        when (mode) {
            Mode.OVERLAY -> overlay.update(state)
            Mode.NOTIFICATION -> updateNotificationLocked(state, force = false)
            Mode.NONE -> Unit
        }
    }

    fun hide() = main { hideLocked() }

    fun shutdown() {
        mainHandler.removeCallbacksAndMessages(null)
        main { hideLocked() }
    }

    private fun hideLocked() {
        overlay.hide()
        cancelFeedbackNotification()
        mode = Mode.NONE
    }

    private fun updateNotificationLocked(state: WakeWordUiState, force: Boolean) {
        val manager = notifications ?: return
        val title = wakeWordPhaseTitle(app, state)
        val body = wakeWordNotificationBody(app, state)
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && title == lastNotificationTitle && body == lastNotificationBody) return
        if (!force && state.phase == WakeWordPhase.LISTENING && now - lastNotificationAt < 120L) return
        lastNotificationTitle = title
        lastNotificationBody = body
        lastNotificationAt = now
        val open = PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(app, CHANNEL_FEEDBACK)
            .setSmallIcon(R.drawable.ic_live_mic)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(30_000L)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        runCatching { manager.notify(FEEDBACK_NOTIFICATION_ID, notification) }
    }

    private fun cancelFeedbackNotification() {
        runCatching { notifications?.cancel(FEEDBACK_NOTIFICATION_ID) }
        lastNotificationTitle = ""
        lastNotificationBody = ""
    }

    private fun ensureChannel() {
        val manager = notifications ?: return
        val channel = NotificationChannel(
            CHANNEL_FEEDBACK,
            app.getString(R.string.wake_word_feedback_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = app.getString(R.string.wake_word_feedback_channel_description)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        runCatching { manager.createNotificationChannel(channel) }
    }

    private fun main(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    companion object {
        private const val CHANNEL_FEEDBACK = "wake_word_feedback"
        private const val FEEDBACK_NOTIFICATION_ID = 8042
    }
}

/** Plays the configured sound, vibration and caption feedback without starting the listener. */
internal object WakeWordFeedbackPreview {
    fun play(context: Context) {
        val app = context.applicationContext
        val settings = WakeWordSettingsStore.read(app)
        val cue = WakeWordCuePlayer()
        if (settings.soundFeedback) cue.play(WakeCue.WAKE)
        if (settings.hapticFeedback) WakeWordHaptics.vibrate(app, WakeCue.WAKE)
        val presenter = WakeWordFeedbackPresenter(app)
        val stable = app.getString(R.string.wake_word_preview_stable)
        val interim = app.getString(R.string.wake_word_preview_interim)
        presenter.show(
            WakeWordUiState(
                phase = WakeWordPhase.LISTENING,
                stableText = stable,
                interimText = interim
            ),
            NoopWakeWordActions,
            settings
        )
        val handler = Handler(Looper.getMainLooper())
        handler.postDelayed({
            presenter.update(
                WakeWordUiState(
                    phase = WakeWordPhase.CONFIRMING,
                    stableText = "$stable $interim",
                    countdownMs = 1_500L,
                    countdownFraction = 1f
                )
            )
        }, 950L)
        handler.postDelayed({
            presenter.update(
                WakeWordUiState(
                    phase = WakeWordPhase.CONFIRMING,
                    stableText = "$stable $interim",
                    countdownMs = 600L,
                    countdownFraction = 0.4f
                )
            )
        }, 1_850L)
        handler.postDelayed({
            presenter.shutdown()
            cue.shutdown()
        }, 2_700L)
    }
}
