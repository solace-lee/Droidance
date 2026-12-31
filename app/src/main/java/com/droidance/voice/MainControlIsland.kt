// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import com.droidance.R
import com.droidance.core.agent.MessageSource
import com.droidance.core.agent.TurnRequest
import com.droidance.core.agent.device.ExecutionSpace
import com.droidance.core.device.agent.device.IMainScreenControl
import com.droidance.core.model.llm.ModelStreamPlan
import com.droidance.runtime.RuntimeProcessClient
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The app keeps the controls, touch handlers and secrets. Shell places only this small surface.
 * One island serves both normal main-screen execution and the persistent floating assistant.
 */
@Suppress("DEPRECATION")
internal class MainControlIsland private constructor(
    private val context: Context,
    private val client: RuntimeProcessClient,
    initialConversationId: String?,
    initialRequestId: String?,
    initialModelPlan: ModelStreamPlan?
) {
    companion object {
        val started = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        private val instanceLock = Any()

        @Volatile
        var current: MainControlIsland? = null
            private set

        fun obtain(
            context: Context,
            client: RuntimeProcessClient,
            conversationId: String,
            requestId: String,
            modelPlan: ModelStreamPlan?
        ): MainControlIsland = synchronized(instanceLock) {
            val existing = current?.takeUnless { it.closed }
            if (existing != null) {
                existing.bindTask(conversationId, requestId, modelPlan)
                existing
            } else {
                MainControlIsland(context, client, conversationId, requestId, modelPlan).also { island ->
                    current = island
                    island.bindTask(conversationId, requestId, modelPlan)
                    island.show()
                }
            }
        }

        fun ensureResident(context: Context, client: RuntimeProcessClient): MainControlIsland =
            synchronized(instanceLock) {
                val existing = current?.takeUnless { it.closed }
                if (existing != null) {
                    existing.setFloatingRequested(true)
                    existing
                } else {
                    MainControlIsland(
                        context,
                        client,
                        client.currentConversationId.value,
                        null,
                        null
                    ).also { island ->
                        island.setFloatingRequested(true)
                        current = island
                        island.show()
                    }
                }
            }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val row = SubtitleIsland(context, live = false)
    private val resumeButton = row.resume
    private val island = ShellControlIsland(context, client, row, ::stop)

    private var conversationId: String = initialConversationId.orEmpty()
    private var requestId: String? = initialRequestId
    private var modelPlan: ModelStreamPlan? = initialModelPlan
    private var lastReply: String = ""
    private var pending = false
    private var detailsExpanded = false
    private val attached get() = !closed && island.visible && power.isInteractive && !keyguard.isKeyguardLocked

    @Volatile
    private var taskActive = initialRequestId != null

    @Volatile
    private var floatingRequested = false

    @Volatile
    private var voiceActive = false

    @Volatile
    private var closed = false

    var id: String = initialRequestId ?: "floating:${UUID.randomUUID()}"
        private set

    var dismissVoice: (() -> Unit)? = null

    private val turn get() = requestId?.let { "turn:$it" }

    val control = object : IMainScreenControl.Stub() {
        override fun active(requestId: String): Boolean =
            taskActive &&
                this@MainControlIsland.requestId == requestId &&
                current === this@MainControlIsland &&
                attached

        override fun clearTarget(requestId: String, x: Int, y: Int): Boolean =
            active(requestId) && island.avoid(x, y)
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = stop()
    }

    private fun show() {
        if (closed) return
        row.changed = island::resize
        row.caption.setOnClickListener {
            if (floatingRequested) {
                detailsExpanded = !detailsExpanded
                render()
            } else {
                island.move()
            }
        }
        row.caption.setOnLongClickListener {
            island.move()
            true
        }
        row.sound.setOnClickListener { openDroidanceApp() }
        row.mic.setOnClickListener { toggleVoice() }
        resumeButton.setOnClickListener {
            if (taskActive) change(client.isPaused.value) else openTextPrompt()
        }
        row.end.setOnClickListener { if (taskActive) stop() else dismissFloating() }
        island.show(scope)
        runCatching { context.registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        scope.launch {
            client.currentTaskTitle.collect { render() }
        }
        scope.launch {
            client.currentAction.collect { render() }
        }
        scope.launch {
            client.isPaused.collect { render() }
        }
        scope.launch {
            client.taskPlan.collect { render() }
        }
        scope.launch {
            client.streamingOutput.collect { render() }
        }
        scope.launch {
            client.lastResponse.collect { reply ->
                if (!taskActive && reply.isNotBlank()) {
                    lastReply = reply
                    render()
                }
            }
        }
        render()
    }

    private fun bindTask(conversationId: String, requestId: String, modelPlan: ModelStreamPlan?) {
        if (closed) return
        this.conversationId = conversationId
        this.requestId = requestId
        this.id = requestId
        this.modelPlan = modelPlan
        this.lastReply = ""
        this.pending = false
        this.detailsExpanded = false
        taskActive = true
        render()
    }

    suspend fun awaitVisible(timeoutMs: Long = client.liveControlAttachTimeoutMs) {
        check(island.awaitVisible(timeoutMs)) { "Main control island is unavailable" }
        val activeId = requestId
        if (activeId != null) check(control.active(activeId)) { "Main control island is not active for this task" }
    }

    suspend fun awaitAttached(timeoutMs: Long): Boolean = island.awaitVisible(timeoutMs)

    fun finishTask(keepResident: Boolean, reply: String) {
        if (closed) return
        taskActive = false
        requestId = null
        lastReply = reply.trim()
        if (keepResident) {
            floatingRequested = true
            render()
        } else {
            close()
        }
    }

    fun setFloatingRequested(enabled: Boolean) {
        if (closed || floatingRequested == enabled) {
            if (!closed) render()
            return
        }
        floatingRequested = enabled
        if (!enabled) detailsExpanded = false
        render()
    }

    fun hasActiveTask(): Boolean = taskActive && !closed

    fun isVisible(): Boolean = attached

    fun voiceVisible(visible: Boolean) {
        voiceActive = visible
        render()
    }

    private fun render() {
        if (closed) return
        val active = taskActive
        val paused = active && client.isPaused.value
        val fallbackTitle = context.getString(
            if (floatingRequested) R.string.app_name else R.string.voice_main
        )
        val title = if (active) {
            client.currentTaskTitle.value.trim().ifBlank { fallbackTitle }
        } else {
            fallbackTitle
        }
        val detail = when {
            !active -> lastReply.trim()
                .replace('\n', ' ')
                .take(240)
                .ifBlank { context.getString(R.string.floating_assistant_ready) }
            paused -> context.getString(R.string.island_hint_paused)
            else -> client.currentAction.value.trim()
                .replace('\n', ' ')
                .take(240)
                .ifBlank { context.getString(R.string.island_hint_working) }
        }
        row.caption.text = title
        row.setProgress(detail)
        row.render(
            listening = voiceActive,
            reading = false,
            paused = paused,
            state = if (paused) R.string.voice_paused else R.string.island_working,
            manualControl = !active,
            liveTaskTitle = "",
            showSound = true,
            floatingMode = floatingRequested,
            taskActive = active
        )
        row.showFloatingDetails(
            expanded = detailsExpanded,
            plan = if (active && floatingRequested) client.taskPlan.value else emptyList(),
            action = if (active) client.currentAction.value else "",
            reply = if (active) client.streamingOutput.value else lastReply
        )
        island.paused = paused || !active
        resumeButton.isEnabled = if (active) !voiceActive else true
        resumeButton.alpha = if (voiceActive && active) 0.4f else 1f
    }

    private fun openTextPrompt() {
        runCatching {
            context.startActivity(
                Intent(context, FloatingPromptActivity::class.java)
                    .putExtra("id", id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.onFailure { toast(R.string.voice_failed) }
    }

    private fun toggleVoice() {
        if (voiceActive) {
            dismissVoice?.invoke()
            return
        }
        val launch = { openVoiceActivity() }
        if (taskActive) change(resume = false, after = launch) else launch()
    }

    private fun openVoiceActivity() {
        runCatching {
            context.startActivity(
                Intent(context, LiveVoiceActivity::class.java)
                    .putExtra("id", id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.onFailure { toast(R.string.voice_failed) }
    }

    private fun change(resume: Boolean, after: () -> Unit = {}) {
        val activeTurn = turn
        if (!taskActive || activeTurn == null) {
            after()
            return
        }
        if (pending || !attached) return
        pending = true
        scope.launch {
            val accepted = withContext(Dispatchers.IO) {
                runCatching {
                    client.command(
                        "mainControl",
                        Bundle().apply {
                            putString("turnId", activeTurn)
                            putBoolean("resume", resume)
                        }
                    ).getBoolean("result")
                }.getOrDefault(false)
            }
            pending = false
            if (!accepted) toast(R.string.voice_stale) else after()
            render()
        }
    }

    fun submitVoiceText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || closed) return
        if (taskActive) {
            steer(clean)
        } else {
            submitNewVoiceTask(clean)
        }
    }

    fun submitPromptText(text: String) = submitVoiceText(text)

    private fun steer(text: String) {
        val activeTurn = turn
        val activeConversation = conversationId
        if (!taskActive || activeTurn == null) {
            submitNewVoiceTask(text)
            return
        }
        scope.launch {
            val accepted = withContext(Dispatchers.IO) {
                runCatching {
                    client.command("steer", Bundle().apply {
                        putString("conversationId", activeConversation)
                        putString("turnId", activeTurn)
                        putString(
                            "request",
                            Json.encodeToString(TurnRequest.create(MessageSource.DIRECT, text))
                        )
                    }).getBoolean("result")
                }.getOrDefault(false)
            }
            if (accepted) change(true) else toast(R.string.voice_stale)
        }
    }

    private fun submitNewVoiceTask(text: String) {
        val targetConversation = conversationId.ifBlank {
            client.currentConversationId.value?.takeIf(String::isNotBlank)
                ?: UUID.randomUUID().toString()
        }
        conversationId = targetConversation
        val request = TurnRequest.create(
            source = MessageSource.DIRECT,
            rawText = text,
            modelPlan = modelPlan,
            executionSpace = ExecutionSpace.MAIN_SCREEN,
            speakReply = false
        )
        scope.launch {
            try {
                client.conversation(
                    conversationId = targetConversation,
                    request = request,
                    stream = {},
                    started = {}
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                lastReply = context.getString(R.string.live_agent_failed)
                render()
            }
        }
    }

    private fun openDroidanceApp() {
        if (!floatingRequested) return
        scope.launch {
            val launchedThroughShell = withContext(Dispatchers.IO) {
                runCatching { client.command("openMainActivity").getBoolean("result") }
                    .getOrDefault(false)
            }
            if (launchedThroughShell) return@launch
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent().setClassName(context.packageName, "com.droidance.MainActivity")
            launch.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            runCatching { context.startActivity(launch) }
                .onFailure { toast(R.string.runtime_unavailable_error) }
        }
    }

    private fun dismissFloating() {
        client.send(
            "floatingAssistantMode",
            Bundle().apply { putString("mode", "HIDDEN") }
        )
        close()
    }

    private fun stop() {
        if (current !== this) return
        if (taskActive) {
            requestId?.let { id ->
                client.send("cancelTurn", Bundle().apply { putString("turnId", "turn:$id") })
            }
            if (floatingRequested) {
                client.send(
                    "floatingAssistantMode",
                    Bundle().apply { putString("mode", "HIDDEN") }
                )
            }
        } else if (floatingRequested) {
            client.send(
                "floatingAssistantMode",
                Bundle().apply { putString("mode", "HIDDEN") }
            )
        }
        close()
    }

    private fun toast(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun close() {
        if (closed) return
        closed = true
        synchronized(instanceLock) {
            if (current === this) current = null
        }
        val dismiss = dismissVoice
        dismissVoice = null
        runCatching { dismiss?.invoke() }
        scope.cancel()
        runCatching { context.unregisterReceiver(screenOffReceiver) }
        island.close()
    }
}
