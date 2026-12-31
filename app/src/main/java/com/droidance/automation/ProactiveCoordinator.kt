// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import android.content.Context
import android.util.Log
import com.droidance.agent.AgentRuntime
import com.droidance.core.agent.AgentState
import com.droidance.core.agent.PublicAssistantText
import com.droidance.core.agent.di.ApplicationScope
import com.droidance.daemon.DeviceExecutionGuard
import com.droidance.daemon.TaskExecutionService
import com.droidance.runtime.RuntimeNotifications
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Evaluates opt-in proactive rules. Notification suggestions never execute a task until the user
 * taps them; auto-run is enabled only by an explicit rule setting and still uses the normal
 * serial Agent, risk checks and human hand-off gates.
 */
@Singleton
class ProactiveCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val store: ProactiveRuleStore,
    private val agentRuntime: AgentRuntime,
    private val notifications: ResidentNotificationAccess,
    private val deviceExecutionGuard: DeviceExecutionGuard
) {
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        store.recoverInterrupted()
        scope.launch(Dispatchers.IO) { notificationLoop() }
        scope.launch(Dispatchers.Default) { executionLoop() }
    }

    private suspend fun notificationLoop() {
        var baselineReady = false
        val seen = linkedSetOf<String>()
        while (currentCoroutineContext().isActive) {
            val rules = store.ownerRules().filter {
                it.enabled && it.triggerType == ProactiveTriggerType.NOTIFICATION
            }
            if (rules.isEmpty()) {
                baselineReady = false
                seen.clear()
                delay(NOTIFICATION_POLL_MS)
                continue
            }
            val loaded = runCatching { notifications.getAllNotifications() }.getOrNull()
            if (loaded == null) {
                delay(NOTIFICATION_POLL_MS)
                continue
            }
            val current = loaded.filterNot { it.packageName == context.packageName }
            if (!baselineReady) {
                current.forEach { seen += it.key + ":" + it.timestamp }
                baselineReady = true
                delay(NOTIFICATION_POLL_MS)
                continue
            }
            current.filter { (it.key + ":" + it.timestamp) !in seen }.forEach { info ->
                val appLabel = runCatching {
                    context.packageManager.getApplicationInfo(info.packageName, 0)
                        .loadLabel(context.packageManager).toString()
                }.getOrDefault(info.appName)
                rules.forEach { rule ->
                    if (ProactiveRuleMatcher.matches(
                            rule = rule,
                            packageName = info.packageName,
                            appName = appLabel,
                            title = info.title,
                            content = info.content,
                            ownPackageName = context.packageName
                    )) onNotification(rule, info)
                }
            }
            current.forEach { seen += it.key + ":" + it.timestamp }
            while (seen.size > MAX_SEEN_NOTIFICATIONS) seen.remove(seen.first())
            delay(NOTIFICATION_POLL_MS)
        }
    }

    private suspend fun executionLoop() {
        while (currentCoroutineContext().isActive) {
            if (agentRuntime.state.value != AgentState.IDLE) {
                delay(500L)
                continue
            }
            val pending = store.claimNext() ?: run {
                delay(750L)
                null
            } ?: continue
            execute(pending)
        }
    }

    fun handleExternalEvent(type: String) {
        val triggerType = runCatching { ProactiveTriggerType.valueOf(type) }.getOrNull() ?: return
        if (triggerType == ProactiveTriggerType.NOTIFICATION) return
        val now = System.currentTimeMillis()
        store.ownerRules().filter { it.enabled && it.triggerType == triggerType }.forEach { rule ->
            val title = when (triggerType) {
                ProactiveTriggerType.CHARGING_CONNECTED -> "Charger connected"
                ProactiveTriggerType.CHARGING_DISCONNECTED -> "Charger disconnected"
                else -> triggerType.name
            }
            val event = ProactivePendingEvent(
                id = "${rule.id}:$triggerType:$now",
                ruleId = rule.id,
                ruleTitle = rule.title,
                instruction = rule.instruction,
                source = "system:$type",
                eventTitle = title,
                fingerprint = "system:$type:${rule.id}:$now",
                occurredAtMs = now,
                queuedAtMs = now
            )
            store.recordTriggered(rule.id, now)
            if (rule.autoRun) {
                store.enqueue(rule, event.source, event.eventTitle, "", event.fingerprint, now)
            } else {
                notifySuggestion(rule, buildPrompt(rule, event))
            }
        }
    }

    fun runRuleNow(ruleId: String): Boolean {
        val rule = store.ownerRules().firstOrNull { it.id == ruleId } ?: return false
        val now = System.currentTimeMillis()
        store.recordTriggered(ruleId, now)
        return store.enqueue(
            rule = rule.copy(enabled = true),
            source = "manual",
            eventTitle = rule.title,
            eventContent = "",
            fingerprint = "manual:${rule.id}:$now",
            nowMs = now
        ) != null
    }

    private fun onNotification(rule: ProactiveRule, info: NotificationInfo) {
        val key = "${info.key}:${info.timestamp}"
        val event = ProactivePendingEvent(
            id = "${rule.id}:$key",
            ruleId = rule.id,
            ruleTitle = rule.title,
            instruction = rule.instruction,
            source = "notification:${info.packageName}",
            eventTitle = info.title,
            eventContent = info.content,
            fingerprint = "notification:${rule.id}:$key",
            occurredAtMs = info.timestamp,
            queuedAtMs = System.currentTimeMillis()
        )
        store.recordTriggered(rule.id, System.currentTimeMillis())
        if (rule.autoRun) {
            store.enqueue(rule, event.source, event.eventTitle, event.eventContent, event.fingerprint)
        } else {
            notifySuggestion(rule, buildPrompt(rule, event))
        }
    }

    private suspend fun execute(pending: ProactivePendingEvent) {
        TaskExecutionService.startExecution(context, pending.ruleTitle)
        try {
            val prompt = buildPrompt(pending)
            val result = agentRuntime.processAutomationInput(
                userInput = prompt,
                conversationId = ProactiveSessionIds.threadId(pending.ruleId),
                prepareDevice = {
                    val preparation = deviceExecutionGuard.prepareForRemoteExecution(
                        "proactive:${pending.ruleId}"
                    )
                    AutoCloseable {
                        deviceExecutionGuard.finishRemoteExecution(preparation, "proactive:${pending.ruleId}")
                    }
                },
                onTurnStarted = {}
            )
            val summary = PublicAssistantText.sanitize(result.response).trim()
            if (summary.isNotBlank()) {
                TaskExecutionService.notifyTaskDone(context, "${pending.ruleTitle}: ${summary.take(240)}")
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Log.e(TAG, "Proactive task failed rule=${pending.ruleId}", error)
            TaskExecutionService.notifyTaskInterrupted(
                context, pending.ruleTitle, error.message?.take(180) ?: error.javaClass.simpleName
            )
        } finally {
            store.complete(pending.id)
            TaskExecutionService.stopExecution(context)
        }
    }

    private fun buildPrompt(rule: ProactiveRule, event: ProactivePendingEvent): String = buildString {
        append(rule.instruction.trim())
        append("\n\n[PROACTIVE_EVENT]")
        append("\nsource=").append(event.source)
        if (event.eventTitle.isNotBlank()) append("\ntitle=").append(event.eventTitle.take(500))
        if (event.eventContent.isNotBlank()) append("\ncontent=").append(event.eventContent.take(2_000))
        append("\n\nThe user configured this rule in advance. Handle the event according to the instruction. ")
        append("Default to a concise summary, checklist or draft; do not send external messages or perform irreversible ")
        append("actions unless the rule explicitly authorizes that safe action. Stop for payment, credentials, ")
        append("verification or other human confirmation boundaries.")
    }

    private fun buildPrompt(pending: ProactivePendingEvent): String = buildString {
        append(pending.instruction.trim())
        append("\n\n[PROACTIVE_EVENT]")
        append("\nsource=").append(pending.source)
        if (pending.eventTitle.isNotBlank()) append("\ntitle=").append(pending.eventTitle.take(500))
        if (pending.eventContent.isNotBlank()) append("\ncontent=").append(pending.eventContent.take(2_000))
        append("\n\nHandle this preconfigured event now. Use verified device state; ")
        append("do not invent business facts and stop at any human confirmation boundary.")
    }

    private fun notifySuggestion(rule: ProactiveRule, prompt: String) {
        RuntimeNotifications.postText(
            context = context,
            id = (NOTIFICATION_BASE_ID + rule.id.hashCode()).and(0x7fffffff),
            title = rule.title,
            text = prompt.take(500),
            prefillPrompt = prompt.take(12_000)
        )
    }

    private companion object {
        const val TAG = "ProactiveCoordinator"
        const val NOTIFICATION_BASE_ID = 12000
        const val NOTIFICATION_POLL_MS = 3_000L
        const val MAX_SEEN_NOTIFICATIONS = 512
    }
}

