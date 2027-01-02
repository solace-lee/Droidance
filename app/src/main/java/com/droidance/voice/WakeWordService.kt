// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.droidance.DroidanceApp
import com.droidance.MainActivity
import com.droidance.R
import com.droidance.agent.AgentRuntime
import com.droidance.core.agent.MessageSource
import com.droidance.core.agent.PublicAssistantText
import com.droidance.core.agent.TurnRequest
import com.droidance.core.agent.device.ExecutionSpace
import com.droidance.core.agent.device.ExecutionSpaceRequestPolicy
import com.droidance.core.model.llm.ModelStreamPlan
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Low-power foreground keyword listener. The bundled model runs fully offline and releases the
 * microphone whenever a wake word is detected, during calibration, or when another voice session
 * starts. Supports multiple wake phrases, continuous follow-ups, voice task interruption, and
 * guided wake-phrase calibration.
 */
@AndroidEntryPoint
class WakeWordService : Service() {
    companion object {
        const val ACTION_START = "com.droidance.wakeword.START"
        const val ACTION_RELOAD = "com.droidance.wakeword.RELOAD"
        const val ACTION_STOP = "com.droidance.wakeword.STOP"
        const val ACTION_INTERRUPT = "com.droidance.wakeword.INTERRUPT"
        const val ACTION_CALIBRATE_START = "com.droidance.wakeword.CALIBRATE_START"
        const val ACTION_CALIBRATE_STOP = "com.droidance.wakeword.CALIBRATE_STOP"
        const val EXTRA_CALIBRATION_PHRASE = "calibration_phrase"
        const val EXTRA_CALIBRATION_SENSITIVITY = "calibration_sensitivity"
        private const val CHANNEL = "wake_word"
        private const val NOTIFICATION_ID = 8041
        private const val TAG = "WakeWordService"
        private const val MAX_CONTINUOUS_TURNS = 8
        private const val CALIBRATION_TRIALS = 5
        private const val CALIBRATION_TRIAL_TIMEOUT_MS = 4_500L
        private const val CALIBRATION_QUIET_MS = 4_000L

        val running = mutableStateOf(false)
        val calibration = MutableStateFlow<WakeCalibrationState?>(null)

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            )
        }

        fun reload(context: Context) {
            if (running.value) {
                context.startService(Intent(context, WakeWordService::class.java).setAction(ACTION_RELOAD))
            }
        }

        fun stop(context: Context) {
            WakeWordSettingsStore.save(
                context,
                WakeWordSettingsStore.read(context).copy(enabled = false)
            )
            running.value = false
            context.stopService(Intent(context, WakeWordService::class.java))
        }

        fun startCalibration(context: Context, phrase: String, sensitivity: Float) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, WakeWordService::class.java).apply {
                    action = ACTION_CALIBRATE_START
                    putExtra(EXTRA_CALIBRATION_PHRASE, phrase)
                    putExtra(EXTRA_CALIBRATION_SENSITIVITY, sensitivity)
                }
            )
        }

        fun stopCalibration(context: Context) {
            context.startService(
                Intent(context, WakeWordService::class.java).setAction(ACTION_CALIBRATE_STOP)
            )
        }
    }

    private sealed interface WakeCommandResult {
        data class Finished(val outcome: AgentRuntime.RuntimeTurnOutcome?) : WakeCommandResult
        data object Interrupted : WakeCommandResult
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Inject lateinit var localCommandHandler: LocalVoiceCommandHandler
    private val client get() = (application as DroidanceApp).runtimeProcessClient
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private var loop: Job? = null
    private var calibrationJob: Job? = null
    private var stopping = false
    private var calibrating = false
    private var resumeWakeAfterCalibration = false
    @Volatile private var activeCommandJob: Job? = null
    @Volatile private var activeCommandInterrupted = false
    private lateinit var cuePlayer: WakeWordCuePlayer
    private lateinit var feedbackPresenter: WakeWordFeedbackPresenter
    private val stopTaskActions = object : WakeWordActions by NoopWakeWordActions {
        override fun stopTask() {
            scope.launch(Dispatchers.IO) { requestActiveCommandStop("overlay_stop") }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                getString(R.string.wake_word_title),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.wake_word_channel_description)
                setShowBadge(false)
            }
        )
        cuePlayer = WakeWordCuePlayer()
        feedbackPresenter = WakeWordFeedbackPresenter(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_CALIBRATE_START) {
            startCalibrationWork(intent)
            return START_NOT_STICKY
        }
        if (action == ACTION_CALIBRATE_STOP) {
            stopCalibrationWork()
            return START_NOT_STICKY
        }
        if (action == ACTION_INTERRUPT) {
            scope.launch(Dispatchers.IO) { requestActiveCommandStop("notification_stop") }
            return START_NOT_STICKY
        }
        if (action == ACTION_STOP || stopping) {
            requestStopEverything()
            return START_NOT_STICKY
        }
        if (calibrating) return START_NOT_STICKY
        val settings = WakeWordSettingsStore.read(this)
        if (!settings.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            showErrorAndStop()
            return START_NOT_STICKY
        }
        val foreground = runCatching {
            startForegroundCompat(notification(R.string.wake_word_listening))
        }
        if (foreground.isFailure) {
            Log.w(TAG, "Unable to enter the foreground", foreground.exceptionOrNull())
            showErrorAndStop()
            return START_NOT_STICKY
        }
        running.value = true
        val previous = loop
        val restart = action == ACTION_RELOAD || previous?.isActive == true
        if (restart && previous != null) previous.cancel()
        if (!restart || previous == null || !previous.isActive) {
            startWakeLoop(previous)
        }
        return START_NOT_STICKY
    }

    private fun startWakeLoop(previous: Job?) {
        loop = scope.launch {
            previous?.cancelAndJoin()
            try {
                runLoop()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Wake word listener failed", error)
                calibrating = false
                disableSettings()
                updateNotification(R.string.wake_word_model_error)
                running.value = false
                delay(2_000)
                stopSelf()
            }
        }
    }

    private suspend fun runLoop() = withContext(Dispatchers.IO) {
        var settings = WakeWordSettingsStore.read(this@WakeWordService)
        if (!settings.enabled) return@withContext
        WakeWordModelFiles.prepare(this@WakeWordService)
        val keywordsFile = WakeWordModelFiles.writeKeywords(
            this@WakeWordService,
            settings.allPhrases
        )
        val spotter = openWakeWordSpotter(
            this@WakeWordService,
            settings.threshold,
            keywordsFile
        )
        Log.i(TAG, "Wake word model initialized with ${settings.allPhrases.size} phrase(s)")
        try {
            while (currentCoroutineContext().isActive) {
                settings = WakeWordSettingsStore.read(this@WakeWordService)
                if (!settings.enabled) break
                if (LiveService.running.value) {
                    updateNotification(R.string.wake_word_live_busy)
                    delay(400)
                    continue
                }
                updateNotification(R.string.wake_word_listening)
                val matched = listenForKeyword(this@WakeWordService, spotter) {
                    !LiveService.running.value && WakeWordSettingsStore.read(this@WakeWordService).enabled
                }
                if (matched.isNullOrBlank()) continue
                Log.i(TAG, "Wake phrase detected: $matched")
                handleWake()
            }
        } finally {
            spotter.release()
            feedbackPresenter.hide()
            if (!WakeWordSettingsStore.read(this@WakeWordService).enabled) stopSelf()
        }
    }

    private suspend fun handleWake() {
        var wakeSettings = WakeWordSettingsStore.read(this)
        val voiceSettings = commandSettings()
        if (voiceSettings == null) {
            showTerminalState(
                WakeWordUiState(
                    phase = WakeWordPhase.ERROR,
                    failure = WakeWordFailure.RECOGNIZER_UNAVAILABLE,
                    detailText = getString(R.string.wake_word_speech_missing)
                ),
                wakeSettings,
                cue = WakeCue.ERROR,
                holdMs = 1_800L
            )
            return
        }

        val wakeCueMs = if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.WAKE) else 0L
        if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.WAKE)
        val listeningPrompt = WakeWordUiState(phase = WakeWordPhase.LISTENING)
        feedbackPresenter.show(listeningPrompt, NoopWakeWordActions, wakeSettings)
        updateNotification(listeningPrompt, wakeSettings.captionsEnabled)
        if (wakeCueMs > 0L) delay(wakeCueMs + 70L)

        val conversationId = UUID.randomUUID().toString()
        var attempt = 0
        var followUp = false
        var continuousTurns = 0
        while (true) {
            wakeSettings = WakeWordSettingsStore.read(this)
            if (!wakeSettings.enabled) {
                finishWakeSession()
                running.value = false
                stopSelf()
                return
            }
            if (followUp && LiveService.running.value) {
                finishWakeSession()
                return
            }
            updateNotification(getString(R.string.wake_word_capturing))
            var sessionPresented = false
            val outcome = runWakeCommandSession(
                context = this,
                voiceSettings = voiceSettings,
                wakeSettings = wakeSettings,
                continuous = followUp
            ) { state, actions ->
                if (!sessionPresented) {
                    feedbackPresenter.show(state, actions, wakeSettings)
                    sessionPresented = true
                } else {
                    feedbackPresenter.update(state)
                }
                updateNotification(state, wakeSettings.captionsEnabled)
            }

            when (outcome) {
                is WakeCommandOutcome.Submitted -> {
                    activeCommandInterrupted = false
                    val processing = WakeWordUiState(
                        phase = WakeWordPhase.PROCESSING,
                        stableText = outcome.text
                    )
                    feedbackPresenter.show(processing, stopTaskActions, wakeSettings)
                    updateNotification(processing, wakeSettings.captionsEnabled)
                    if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.SEND)
                    if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.SEND)

                    val execution = executeWakeCommand(outcome.text, wakeSettings, conversationId)
                    if (execution is WakeCommandResult.Interrupted) {
                        showStoppedState(wakeSettings)
                        return
                    }
                    val result = (execution as WakeCommandResult.Finished).outcome
                    if (result == null) {
                        showTerminalState(
                            WakeWordUiState(
                                phase = WakeWordPhase.ERROR,
                                stableText = outcome.text,
                                failure = WakeWordFailure.REQUEST_FAILED,
                                detailText = getString(R.string.wake_word_model_missing)
                            ),
                            wakeSettings,
                            cue = WakeCue.ERROR,
                            holdMs = 1_800L
                        )
                        return
                    }
                    val reply = if (result.modelRequestFailed || result.status in setOf("error", "cancelled")) {
                        ""
                    } else {
                        PublicAssistantText.sanitize(result.response).trim()
                    }
                    if (result.modelRequestFailed || result.status in setOf("error", "cancelled")) {
                        showTerminalState(
                            WakeWordUiState(
                                phase = WakeWordPhase.ERROR,
                                stableText = outcome.text,
                                failure = WakeWordFailure.REQUEST_FAILED,
                                detailText = getString(R.string.wake_word_command_failed)
                            ),
                            wakeSettings,
                            cue = WakeCue.ERROR,
                            holdMs = 1_600L
                        )
                        return
                    }
                    val completed = WakeWordUiState(
                        phase = WakeWordPhase.COMPLETED,
                        stableText = outcome.text,
                        detailText = reply.take(240).ifBlank { null }
                    )
                    feedbackPresenter.update(completed)
                    updateNotification(completed, wakeSettings.captionsEnabled)
                    if (reply.isNotBlank()) {
                        runCatching { speakReply(this@WakeWordService, voiceSettings, reply) }
                        delay(500L)
                    }

                    val latest = WakeWordSettingsStore.read(this)
                    if (latest.enabled && latest.continuousConversation &&
                        continuousTurns < MAX_CONTINUOUS_TURNS && !LiveService.running.value
                    ) {
                        continuousTurns += 1
                        followUp = true
                        continue
                    }
                    delay(1_000L)
                    finishWakeSession()
                    return
                }
                is WakeCommandOutcome.Cancelled -> {
                    val cancelled = WakeWordUiState(
                        phase = WakeWordPhase.CANCELLED,
                        detailText = if (followUp) getString(R.string.wake_word_continuous_ended) else null
                    )
                    feedbackPresenter.update(cancelled)
                    updateNotification(cancelled, wakeSettings.captionsEnabled)
                    if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.CANCEL)
                    if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.CANCEL)
                    delay(if (followUp) 450L else 700L)
                    finishWakeSession()
                    return
                }
                is WakeCommandOutcome.Timeout -> {
                    if (followUp) {
                        finishWakeSession()
                        return
                    }
                    attempt += 1
                    val timedOut = WakeWordUiState(
                        phase = WakeWordPhase.ERROR,
                        failure = WakeWordFailure.NO_SPEECH,
                        detailText = getString(R.string.wake_word_error_no_speech)
                    )
                    feedbackPresenter.update(timedOut)
                    updateNotification(timedOut, wakeSettings.captionsEnabled)
                    if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.ERROR)
                    if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.ERROR)
                    if (attempt >= 2) {
                        delay(1_500L)
                        finishWakeSession()
                        return
                    }
                    // Auto-listen once more without asking for the wake word again.
                    delay(600L)
                    updateNotification(getString(R.string.wake_word_capturing))
                }
                is WakeCommandOutcome.Failed -> {
                    val failed = WakeWordUiState(
                        phase = WakeWordPhase.ERROR,
                        failure = outcome.failure,
                        detailText = getString(
                            if (outcome.failure == WakeWordFailure.RECOGNIZER_UNAVAILABLE) {
                                R.string.wake_word_speech_missing
                            } else {
                                R.string.wake_word_command_failed
                            }
                        )
                    )
                    showTerminalState(failed, wakeSettings, cue = WakeCue.ERROR, holdMs = 1_600L)
                    return
                }
            }
        }
    }

    private suspend fun executeWakeCommand(
        command: String,
        wakeSettings: WakeWordSettings,
        conversationId: String
    ): WakeCommandResult = coroutineScope {
        if (activeCommandInterrupted) return@coroutineScope WakeCommandResult.Interrupted
        val done = AtomicBoolean(false)
        val interrupted = AtomicBoolean(false)
        val commandJob = async(Dispatchers.IO) {
            runCatching { runCommand(command, conversationId) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        }
        activeCommandJob = commandJob
        val interruptJob = launch(Dispatchers.IO) {
            val spotter = runCatching {
                val keywords = WakeWordModelFiles.writeInterruptKeywords(this@WakeWordService)
                val threshold = (wakeSettings.threshold - 0.05f).coerceIn(0.10f, 0.40f)
                openWakeWordSpotter(this@WakeWordService, threshold, keywords)
            }.getOrNull() ?: return@launch
            try {
                while (!done.get() && commandJob.isActive && !LiveService.running.value) {
                    val detected = runCatching {
                        listenForKeyword(this@WakeWordService, spotter) {
                            !done.get() && commandJob.isActive && !LiveService.running.value
                        }
                    }.getOrNull()
                    if (detected != null && !done.get()) {
                        interrupted.set(true)
                        requestActiveCommandStop("voice_interrupt")
                        break
                    }
                }
            } finally {
                spotter.release()
            }
        }
        val result = try {
            commandJob.await()
        } catch (cancel: CancellationException) {
            if (interrupted.get() || activeCommandInterrupted) null else throw cancel
        } finally {
            done.set(true)
            if (activeCommandJob === commandJob) activeCommandJob = null
            interruptJob.cancelAndJoin()
        }
        if (interrupted.get() || activeCommandInterrupted) WakeCommandResult.Interrupted
        else WakeCommandResult.Finished(result)
    }

    private fun requestActiveCommandStop(origin: String) {
        activeCommandInterrupted = true
        runCatching {
            client.command("emergencyStop", Bundle().apply { putString("origin", origin) })
        }
        activeCommandJob?.cancel()
    }

    private suspend fun finishWakeSession() {
        feedbackPresenter.hide()
        updateNotification(R.string.wake_word_listening)
    }

    private suspend fun showTerminalState(
        state: WakeWordUiState,
        wakeSettings: WakeWordSettings,
        cue: WakeCue,
        holdMs: Long
    ) {
        feedbackPresenter.show(state, NoopWakeWordActions, wakeSettings)
        updateNotification(state, wakeSettings.captionsEnabled)
        if (wakeSettings.soundFeedback) cuePlayer.play(cue)
        if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, cue)
        delay(holdMs)
        finishWakeSession()
    }

    private suspend fun showStoppedState(wakeSettings: WakeWordSettings) {
        val state = WakeWordUiState(
            phase = WakeWordPhase.CANCELLED,
            detailText = getString(R.string.wake_word_task_stopped)
        )
        feedbackPresenter.show(state, NoopWakeWordActions, wakeSettings)
        updateNotification(state, wakeSettings.captionsEnabled)
        if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.CANCEL)
        if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.CANCEL)
        delay(900L)
        finishWakeSession()
    }

    private suspend fun runCommand(
        command: String,
        conversationId: String
    ): AgentRuntime.RuntimeTurnOutcome? {
        val local = runCatching { localCommandHandler.handle(command) }.getOrNull()
        if (local != null) {
            val followUp = local.followUpPrompt
            if (followUp != null) {
                runAgentCommand(followUp, conversationId)?.let { outcome ->
                    return outcome
                }
            }
            return AgentRuntime.RuntimeTurnOutcome(
                response = local.reply,
                status = "direct_reply",
                completion = null
            )
        }
        return runAgentCommand(command, conversationId)
    }

    private suspend fun runAgentCommand(
        command: String,
        conversationId: String
    ): AgentRuntime.RuntimeTurnOutcome? {
        val providers = voiceProviders(this)
        val config = providers.getDefaultConfig() ?: return null
        val model = providers.getCurrentModel(config).takeIf(String::isNotBlank) ?: return null
        val plan = ModelStreamPlan.fromProvider(config, model, imageIncluded = false)
        val request = TurnRequest.create(
            source = MessageSource.DIRECT,
            rawText = command,
            modelPlan = plan,
            executionSpace = if (ExecutionSpaceRequestPolicy.requiresMainScreen(command)) {
                ExecutionSpace.MAIN_SCREEN
            } else {
                null
            },
            speakReply = false
        )
        return client.conversation(
            conversationId = conversationId,
            request = request,
            stream = {},
            started = {}
        )
    }

    private fun commandSettings(): VoiceSettings? {
        val saved = runCatching { VoiceSettings.read(this) }
            .getOrElse { VoiceSettings.load(this) }
        return when {
            saved.inputReady(this) -> saved
            LocalModel.SENSE_VOICE.installed(this) -> saved.copy(inputSource = LOCAL_VOICE)
            else -> null
        }
    }

    private fun startCalibrationWork(intent: Intent) {
        if (calibrating) return
        val phrase = intent.getStringExtra(EXTRA_CALIBRATION_PHRASE)
            ?.let(WakeWordSettings::normalizePhrase)
            .orEmpty()
        val sensitivity = intent.getFloatExtra(
            EXTRA_CALIBRATION_SENSITIVITY,
            WakeWordSettings.DEFAULT_SENSITIVITY
        ).coerceIn(WakeWordSettings.MIN_SENSITIVITY, WakeWordSettings.MAX_SENSITIVITY)
        if (phrase.isBlank()) return
        val foreground = runCatching {
            startForegroundCompat(notification(R.string.wake_word_calibrating))
        }
        if (foreground.isFailure) {
            calibration.value = WakeCalibrationState(
                active = false,
                phase = WakeCalibrationPhase.ERROR,
                phrase = phrase,
                sensitivity = sensitivity,
                errorMessage = "foreground"
            )
            stopSelf()
            return
        }
        resumeWakeAfterCalibration = WakeWordSettingsStore.read(this).enabled
        calibrating = true
        val previousLoop = loop
        loop = null
        previousLoop?.cancel()
        calibration.value = WakeCalibrationState(
            active = true,
            phase = WakeCalibrationPhase.PREPARING,
            phrase = phrase,
            sensitivity = sensitivity,
            totalTrials = CALIBRATION_TRIALS
        )
        calibrationJob = scope.launch {
            try {
                previousLoop?.cancelAndJoin()
                runCalibration(phrase, sensitivity)
            } catch (cancel: CancellationException) {
                calibration.value = calibration.value?.copy(
                    active = false,
                    phase = WakeCalibrationPhase.CANCELLED
                )
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Wake calibration failed", error)
                calibration.value = WakeCalibrationState(
                    active = false,
                    phase = WakeCalibrationPhase.ERROR,
                    phrase = phrase,
                    sensitivity = sensitivity,
                    totalTrials = CALIBRATION_TRIALS,
                    errorMessage = error.message
                )
            } finally {
                completeCalibrationSession()
            }
        }
    }

    private fun stopCalibrationWork() {
        if (!calibrating) return
        calibration.value = calibration.value?.copy(
            active = false,
            phase = WakeCalibrationPhase.CANCELLED
        )
        calibrationJob?.cancel()
    }

    private suspend fun runCalibration(phrase: String, sensitivity: Float) {
        WakeWordModelFiles.prepare(this)
        val keywords = WakeWordModelFiles.writeCalibrationKeywords(this, phrase)
        val threshold = (0.40f - sensitivity * 0.30f).coerceIn(0.10f, 0.40f)
        val spotter = openWakeWordSpotter(this, threshold, keywords)
        val cueEnabled = WakeWordSettingsStore.read(this).soundFeedback
        try {
            var hits = 0
            var misses = 0
            var falseWakes = 0
            for (trial in 1..CALIBRATION_TRIALS) {
                calibration.value = WakeCalibrationState(
                    active = true,
                    phase = WakeCalibrationPhase.PROMPT,
                    phrase = phrase,
                    sensitivity = sensitivity,
                    trial = trial,
                    totalTrials = CALIBRATION_TRIALS,
                    hits = hits,
                    misses = misses
                )
                val cueMs = if (cueEnabled) cuePlayer.play(WakeCue.SEND) else 0L
                delay(maxOf(450L, cueMs + 120L))
                calibration.value = calibration.value?.copy(phase = WakeCalibrationPhase.LISTENING)
                val detected = withTimeoutOrNull(CALIBRATION_TRIAL_TIMEOUT_MS) {
                    listenForKeyword(this@WakeWordService, spotter) { calibrating }
                }
                if (detected != null) hits += 1 else misses += 1
                calibration.value = WakeCalibrationState(
                    active = true,
                    phase = WakeCalibrationPhase.PROMPT,
                    phrase = phrase,
                    sensitivity = sensitivity,
                    trial = trial,
                    totalTrials = CALIBRATION_TRIALS,
                    hits = hits,
                    misses = misses,
                    lastDetected = detected != null
                )
                delay(550L)
            }
            delay(400L)
            calibration.value = WakeCalibrationState(
                active = true,
                phase = WakeCalibrationPhase.QUIET,
                phrase = phrase,
                sensitivity = sensitivity,
                trial = CALIBRATION_TRIALS,
                totalTrials = CALIBRATION_TRIALS,
                hits = hits,
                misses = misses
            )
            delay(500L)
            val falseDetection = withTimeoutOrNull(CALIBRATION_QUIET_MS) {
                listenForKeyword(this@WakeWordService, spotter) { calibrating }
            }
            if (falseDetection != null) falseWakes = 1
            val (recommended, advice) = wakeCalibrationAdvice(
                sensitivity = sensitivity,
                hits = hits,
                misses = misses,
                falseWakes = falseWakes
            )
            calibration.value = WakeCalibrationState(
                active = false,
                phase = WakeCalibrationPhase.FINISHED,
                phrase = phrase,
                sensitivity = sensitivity,
                trial = CALIBRATION_TRIALS,
                totalTrials = CALIBRATION_TRIALS,
                hits = hits,
                misses = misses,
                falseWakes = falseWakes,
                recommendedSensitivity = recommended,
                advice = advice
            )
        } finally {
            spotter.release()
        }
    }

    private fun completeCalibrationSession() {
        if (!calibrating) return
        calibrating = false
        calibrationJob = null
        if (stopping) return
        val resume = resumeWakeAfterCalibration && WakeWordSettingsStore.read(this).enabled
        if (resume) {
            val foreground = runCatching {
                startForegroundCompat(notification(R.string.wake_word_listening))
            }
            if (foreground.isSuccess) {
                running.value = true
                updateNotification(R.string.wake_word_listening)
                startWakeLoop(null)
            } else {
                running.value = false
                stopSelf()
            }
        } else {
            running.value = false
            stopSelf()
        }
    }

    private fun requestStopEverything() {
        if (::feedbackPresenter.isInitialized) feedbackPresenter.hide()
        if (calibrating) {
            calibrating = false
            calibrationJob?.cancel()
            calibrationJob = null
            calibration.value = calibration.value?.copy(
                active = false,
                phase = WakeCalibrationPhase.CANCELLED
            )
        }
        disableSettings()
        running.value = false
        stopSelf()
    }

    private fun startForegroundCompat(value: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, value, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, value)
        }
    }

    private fun notification(textRes: Int): Notification =
        notification(getString(textRes), showInterruptAction = false)

    private fun notification(
        content: CharSequence,
        showInterruptAction: Boolean = false
    ): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val interrupt = PendingIntent.getService(
            this,
            2,
            Intent(this, WakeWordService::class.java).setAction(ACTION_INTERRUPT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_live_mic)
            .setContentTitle(getString(R.string.wake_word_active))
            .setContentText(content)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (showInterruptAction) {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.wake_word_action_stop_task),
                    interrupt
                ).build()
            )
        } else {
            builder.addAction(
                Notification.Action.Builder(null, getString(R.string.wake_word_stop), stop).build()
            )
        }
        return builder.build()
    }

    private fun updateNotification(textRes: Int) {
        runCatching { notifications.notify(NOTIFICATION_ID, notification(textRes)) }
    }

    private fun updateNotification(content: CharSequence) {
        runCatching { notifications.notify(NOTIFICATION_ID, notification(content, false)) }
    }

    private fun updateNotification(state: WakeWordUiState, captionsEnabled: Boolean = true) {
        val content = if (captionsEnabled) {
            wakeWordNotificationBody(this, state).replace('\n', ' ')
        } else {
            wakeWordPhaseTitle(this, state)
        }
        runCatching {
            notifications.notify(
                NOTIFICATION_ID,
                notification(content, showInterruptAction = state.phase == WakeWordPhase.PROCESSING)
            )
        }
    }

    private fun showErrorAndStop() {
        disableSettings()
        running.value = false
        stopSelf()
    }

    private fun disableSettings() {
        runCatching {
            WakeWordSettingsStore.save(
                this,
                WakeWordSettingsStore.read(this).copy(enabled = false)
            )
        }
    }

    override fun onDestroy() {
        stopping = true
        running.value = false
        if (calibrating) {
            calibrating = false
            calibrationJob?.cancel()
            calibrationJob = null
            calibration.value = calibration.value?.let {
                if (it.active) it.copy(active = false, phase = WakeCalibrationPhase.CANCELLED) else it
            }
        }
        if (::feedbackPresenter.isInitialized) feedbackPresenter.shutdown()
        if (::cuePlayer.isInitialized) cuePlayer.shutdown()
        loop?.cancel()
        calibrationJob?.cancel()
        loop = null
        scope.cancel()
        super.onDestroy()
    }
}
