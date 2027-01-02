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
import java.time.LocalDateTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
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
    private val recentFingerprints = Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 512
        }
    )
    private val lastExternalEventByRule = ConcurrentHashMap<String, Long>()
    private val dailyFired = ConcurrentHashMap<String, String>()

    fun start() {
        if (started) return
        started = true
        store.recoverInterrupted()
        scope.launch(Dispatchers.IO) { notificationLoop() }
        scope.launch(Dispatchers.Default) { executionLoop() }
        scope.launch(Dispatchers.Default) { dailyTimeLoop() }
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
        handleExternalEvent(ProactiveEvent(
            type = triggerType,
            source = "system:$type",
            title = externalEventTitle(triggerType, ProactiveEvent(triggerType, "system:$type"))
        ))
    }

    fun handleExternalEvent(event: ProactiveEvent) {
        if (event.type == ProactiveTriggerType.TIME_DAILY) return
        val now = System.currentTimeMillis()
        val appName = event.packageName.takeIf(String::isNotBlank)?.let { pkg ->
            runCatching {
                context.packageManager.getApplicationInfo(pkg, 0)
                    .loadLabel(context.packageManager).toString()
            }.getOrDefault(pkg)
        }.orEmpty()
        val matchingRules = store.ownerRules().filter { rule ->
            ProactiveEventMatcher.matches(
                rule = rule,
                event = event,
                appName = appName,
                ownPackageName = context.packageName
            )
        }
        matchingRules.forEach { rule ->
            if (event.type == ProactiveTriggerType.NOTIFICATION) {
                val dedupe = "notification:${rule.id}:${event.packageName}:${event.title}:${event.content}"
                if (!rememberFingerprint(dedupe)) return@forEach
            }
            if (event.type != ProactiveTriggerType.NOTIFICATION) {
                val stateKey = when (event.type) {
                    ProactiveTriggerType.APP_FOREGROUND -> event.packageName
                    ProactiveTriggerType.WIFI_CONNECTED,
                    ProactiveTriggerType.WIFI_DISCONNECTED -> event.networkName
                    ProactiveTriggerType.BLUETOOTH_CONNECTED,
                    ProactiveTriggerType.BLUETOOTH_DISCONNECTED -> event.deviceName
                    else -> ""
                }
                val debounceKey = "${rule.id}:${event.type}:$stateKey"
                val previous = lastExternalEventByRule[debounceKey]
                val debounceMs = when (event.type) {
                    ProactiveTriggerType.BATTERY_CHARGED -> BATTERY_CHARGED_COOLDOWN_MS
                    ProactiveTriggerType.BATTERY_LOW -> BATTERY_LOW_COOLDOWN_MS
                    else -> EVENT_DEBOUNCE_MS
                }
                if (previous != null && now - previous < debounceMs) return@forEach
                lastExternalEventByRule[debounceKey] = now
            }
            val title = event.title.ifBlank { externalEventTitle(event.type, event) }
            val content = buildString {
                if (event.content.isNotBlank()) append(event.content)
                if (event.packageName.isNotBlank() && event.packageName != appName) {
                    if (isNotEmpty()) append('\n')
                    append("package=").append(event.packageName)
                }
                if (appName.isNotBlank() && appName != event.packageName && event.type in setOf(
                        ProactiveTriggerType.APP_FOREGROUND,
                        ProactiveTriggerType.NOTIFICATION
                    )) {
                    if (isNotEmpty()) append('\n')
                    append("app=").append(appName)
                }
                if (event.networkName.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("network=").append(event.networkName)
                }
                if (event.deviceName.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("device=").append(event.deviceName)
                }
                if (event.batteryPercent >= 0) {
                    if (isNotEmpty()) append('\n')
                    append("battery=").append(event.batteryPercent).append('%')
                }
            }.take(2_000)
            val fingerprint = event.fingerprint.takeIf(String::isNotBlank)
                ?.let { "${rule.id}:$it:$now" }
                ?: "event:${event.type}:${rule.id}:$now"
            dispatch(
                rule = rule,
                source = event.source.ifBlank { "system:${event.type.name}" },
                title = title,
                content = content,
                fingerprint = fingerprint,
                occurredAtMs = event.occurredAtMs.takeIf { it > 0L } ?: now,
                nowMs = now
            )
        }
    }

    private suspend fun dailyTimeLoop() {
        val formatter = DateTimeFormatter.ofPattern("HH:mm")
        while (currentCoroutineContext().isActive) {
            runCatching {
                val now = LocalDateTime.now()
                val minuteKey = now.format(formatter)
                val dayKey = now.toLocalDate().toString() + ":" + minuteKey
                val rules = store.ownerRules().filter {
                    it.enabled && ProactiveEventMatcher.isDailyTimeDue(it, minuteKey)
                }
                val nowMs = System.currentTimeMillis()
                rules.forEach { rule ->
                    val lastAt = rule.lastTriggeredAtMs
                    if (lastAt > 0L) {
                        val last = LocalDateTime.ofInstant(Instant.ofEpochMilli(lastAt), ZoneId.systemDefault())
                        if (last.toLocalDate() == now.toLocalDate() && last.format(formatter) == minuteKey) {
                            return@forEach
                        }
                    }
                    val previous = dailyFired.put(rule.id, dayKey)
                    if (previous == dayKey) return@forEach
                    dispatch(
                        rule = rule,
                        source = "time:daily",
                        title = "Daily $minuteKey",
                        content = "",
                        fingerprint = "time:${rule.id}:$dayKey",
                        occurredAtMs = nowMs,
                        nowMs = nowMs
                    )
                }
            }
            delay(15_000L)
        }
    }

    private fun dispatch(
        rule: ProactiveRule,
        source: String,
        title: String,
        content: String,
        fingerprint: String,
        occurredAtMs: Long,
        nowMs: Long
    ) {
        val event = ProactivePendingEvent(
            id = "${rule.id}:$fingerprint",
            ruleId = rule.id,
            ruleTitle = rule.title,
            instruction = rule.instruction,
            source = source.take(120),
            eventTitle = title.take(500),
            eventContent = content.take(2_000),
            fingerprint = fingerprint.take(300),
            occurredAtMs = occurredAtMs,
            queuedAtMs = nowMs
        )
        store.recordTriggered(rule.id, nowMs)
        if (rule.autoRun) {
            store.enqueue(rule, event.source, event.eventTitle, event.eventContent, event.fingerprint, nowMs)
        } else {
            notifySuggestion(rule, buildPrompt(rule, event))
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
        val fingerprint = "notification:${rule.id}:$key"
        val dedupe = "notification:${rule.id}:${info.packageName}:${info.title}:${info.content}"
        if (!rememberFingerprint(dedupe)) return
        val event = ProactivePendingEvent(
            id = "${rule.id}:$key",
            ruleId = rule.id,
            ruleTitle = rule.title,
            instruction = rule.instruction,
            source = "notification:${info.packageName}",
            eventTitle = info.title,
            eventContent = info.content,
            fingerprint = fingerprint,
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

    private fun rememberFingerprint(fingerprint: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recentFingerprints) {
            val previous = recentFingerprints[fingerprint]
            if (previous != null && now - previous < FINGERPRINT_RETENTION_MS) return false
            recentFingerprints[fingerprint] = now
            return true
        }
    }

    private fun externalEventTitle(type: ProactiveTriggerType, event: ProactiveEvent): String = when (type) {
        ProactiveTriggerType.CHARGING_CONNECTED -> "Charger connected"
        ProactiveTriggerType.CHARGING_DISCONNECTED -> "Charger disconnected"
        ProactiveTriggerType.WIFI_CONNECTED -> "WiFi connected"
        ProactiveTriggerType.WIFI_DISCONNECTED -> "WiFi disconnected"
        ProactiveTriggerType.BLUETOOTH_CONNECTED -> "Bluetooth connected"
        ProactiveTriggerType.BLUETOOTH_DISCONNECTED -> "Bluetooth disconnected"
        ProactiveTriggerType.TIME_DAILY -> "Daily time reached"
        ProactiveTriggerType.BATTERY_LOW -> "Battery low"
        ProactiveTriggerType.BATTERY_CHARGED -> "Battery charged"
        ProactiveTriggerType.APP_FOREGROUND -> "App in foreground"
        ProactiveTriggerType.NOTIFICATION -> event.title.ifBlank { "Notification" }
    }

    private companion object {
        const val TAG = "ProactiveCoordinator"
        const val NOTIFICATION_BASE_ID = 12000
        const val NOTIFICATION_POLL_MS = 3_000L
        const val MAX_SEEN_NOTIFICATIONS = 512
        const val EVENT_DEBOUNCE_MS = 5_000L
        const val BATTERY_LOW_COOLDOWN_MS = 30 * 60 * 1000L
        const val BATTERY_CHARGED_COOLDOWN_MS = 12 * 60 * 60 * 1000L
        const val FINGERPRINT_RETENTION_MS = 30 * 60 * 1000L
    }
}

