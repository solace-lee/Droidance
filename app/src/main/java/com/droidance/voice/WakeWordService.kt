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
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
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
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Low-power foreground keyword listener. The bundled model runs fully offline and
 * releases the microphone whenever a wake word is detected or another voice session starts.
 */
class WakeWordService : Service() {
    companion object {
        const val ACTION_START = "com.droidance.wakeword.START"
        const val ACTION_RELOAD = "com.droidance.wakeword.RELOAD"
        const val ACTION_STOP = "com.droidance.wakeword.STOP"
        private const val CHANNEL = "wake_word"
        private const val NOTIFICATION_ID = 8041
        private const val SAMPLE_RATE = 16_000
        private const val TAG = "WakeWordService"

        val running = mutableStateOf(false)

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
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client get() = (application as DroidanceApp).runtimeProcessClient
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private var loop: Job? = null
    private var stopping = false
    private lateinit var cuePlayer: WakeWordCuePlayer
    private lateinit var feedbackPresenter: WakeWordFeedbackPresenter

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
        if (action == ACTION_STOP || stopping) {
            if (::feedbackPresenter.isInitialized) feedbackPresenter.hide()
            disableSettings()
            running.value = false
            stopSelf()
            return START_NOT_STICKY
        }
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
            loop = scope.launch {
                previous?.cancelAndJoin()
                try {
                    runLoop()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w(TAG, "Wake word listener failed", error)
                    disableSettings()
                    updateNotification(R.string.wake_word_model_error)
                    running.value = false
                    delay(2_000)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runLoop() = withContext(Dispatchers.IO) {
        var settings = WakeWordSettingsStore.read(this@WakeWordService)
        if (!settings.enabled) return@withContext
        WakeWordModelFiles.prepare(this@WakeWordService)
        val keywordsFile = WakeWordModelFiles.writeKeywords(this@WakeWordService, settings.phrase)
        val spotter = openSpotter(settings, keywordsFile)
        Log.i(TAG, "Wake word model initialized")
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
                val detected = listenForWake(spotter) {
                    !LiveService.running.value && WakeWordSettingsStore.read(this@WakeWordService).enabled
                }
                if (!detected) continue

                try {
                    handleWake()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w(TAG, "Wake command session failed", error)
                    feedbackPresenter.hide()
                    updateNotification(R.string.wake_word_command_failed)
                    delay(1_200L)
                }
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

        var attempt = 0
        while (attempt < 2) {
            wakeSettings = WakeWordSettingsStore.read(this)
            updateNotification(getString(R.string.wake_word_capturing))
            var sessionPresented = false
            val outcome = runWakeCommandSession(
                context = this,
                voiceSettings = voiceSettings,
                wakeSettings = wakeSettings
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
                    val processing = WakeWordUiState(
                        phase = WakeWordPhase.PROCESSING,
                        stableText = outcome.text
                    )
                    feedbackPresenter.update(processing)
                    updateNotification(processing, wakeSettings.captionsEnabled)
                    if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.SEND)
                    if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.SEND)

                    val result = runCatching { runCommand(outcome.text) }
                        .onFailure { error ->
                            if (error is CancellationException) throw error
                        }
                        .getOrNull()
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
                    delay(1_000L)
                    feedbackPresenter.hide()
                    updateNotification(R.string.wake_word_listening)
                    return
                }
                is WakeCommandOutcome.Cancelled -> {
                    val cancelled = WakeWordUiState(phase = WakeWordPhase.CANCELLED)
                    feedbackPresenter.update(cancelled)
                    updateNotification(cancelled, wakeSettings.captionsEnabled)
                    if (wakeSettings.soundFeedback) cuePlayer.play(WakeCue.CANCEL)
                    if (wakeSettings.hapticFeedback) WakeWordHaptics.vibrate(this, WakeCue.CANCEL)
                    delay(700L)
                    feedbackPresenter.hide()
                    updateNotification(R.string.wake_word_listening)
                    return
                }
                is WakeCommandOutcome.Timeout -> {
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
                        feedbackPresenter.hide()
                        updateNotification(R.string.wake_word_listening)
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
        feedbackPresenter.hide()
        updateNotification(R.string.wake_word_listening)
    }

    private suspend fun runCommand(command: String): AgentRuntime.RuntimeTurnOutcome? {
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
            conversationId = UUID.randomUUID().toString(),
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

    private fun openSpotter(settings: WakeWordSettings, keywordsFile: File): KeywordSpotter {
        val model = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = WakeWordModelFiles.file(this, WakeWordModelFiles.ENCODER).absolutePath,
                decoder = WakeWordModelFiles.file(this, WakeWordModelFiles.DECODER).absolutePath,
                joiner = WakeWordModelFiles.file(this, WakeWordModelFiles.JOINER).absolutePath
            ),
            tokens = WakeWordModelFiles.file(this, WakeWordModelFiles.TOKENS).absolutePath,
            numThreads = 1,
            provider = "cpu",
            modelType = "zipformer2"
        )
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80, dither = 0f),
            modelConfig = model,
            maxActivePaths = 4,
            keywordsFile = keywordsFile.absolutePath,
            keywordsScore = 1.5f,
            keywordsThreshold = settings.threshold,
            numTrailingBlanks = 1
        )
        return KeywordSpotter(config = config)
    }

    private suspend fun listenForWake(
        spotter: KeywordSpotter,
        shouldContinue: () -> Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        check(
            ContextCompat.checkSelfPermission(
                this@WakeWordService,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) { "Microphone permission is missing" }
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimum > 0) { "Wake word audio buffer unavailable" }
        val chunkBytes = SAMPLE_RATE / 10 * 2
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, chunkBytes * 4)
        )
        val stream = spotter.createStream()
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED) { "Wake word microphone unavailable" }
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "Wake word microphone did not start"
            }
            val buffer = ShortArray(SAMPLE_RATE / 10)
            while (currentCoroutineContext().isActive) {
                if (!shouldContinue()) return@withContext false
                val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                check(count > 0) { "Wake word microphone read failed" }
                val samples = FloatArray(count) { buffer[it] / 32768f }
                stream.acceptWaveform(samples, SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotBlank()) {
                        spotter.reset(stream)
                        return@withContext true
                    }
                }
            }
            false
        } finally {
            runCatching { stream.release() }
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    private fun startForegroundCompat(value: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, value, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, value)
        }
    }

    private fun notification(textRes: Int): Notification {
        return notification(getString(textRes))
    }

    private fun notification(content: CharSequence): Notification {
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
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_live_mic)
            .setContentTitle(getString(R.string.wake_word_active))
            .setContentText(content)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.wake_word_stop), stop).build())
            .build()
    }

    private fun updateNotification(textRes: Int) {
        runCatching { notifications.notify(NOTIFICATION_ID, notification(textRes)) }
    }

    private fun updateNotification(content: CharSequence) {
        runCatching { notifications.notify(NOTIFICATION_ID, notification(content)) }
    }

    private fun updateNotification(state: WakeWordUiState, captionsEnabled: Boolean = true) {
        val content = if (captionsEnabled) {
            wakeWordNotificationBody(this, state).replace('\n', ' ')
        } else {
            wakeWordPhaseTitle(this, state)
        }
        runCatching { notifications.notify(NOTIFICATION_ID, notification(content)) }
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
        if (::feedbackPresenter.isInitialized) feedbackPresenter.shutdown()
        if (::cuePlayer.isInitialized) cuePlayer.shutdown()
        loop?.cancel()
        loop = null
        scope.cancel()
        super.onDestroy()
    }
}
