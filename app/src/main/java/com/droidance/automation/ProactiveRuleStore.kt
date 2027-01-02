// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import com.droidance.memory.MarkdownFileManager
import com.droidance.runtime.RuntimeProcessClient
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Durable active-assistant rules and their pending auto-run queue. The resident owner is the
 * writer; the presentation process only mirrors the latest rule list through RuntimeProcessClient.
 */
@Singleton
class ProactiveRuleStore @Inject constructor(
    private val fileManager: MarkdownFileManager,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>? = null
) {
    @Serializable
    private data class Document(
        val schemaVersion: Int = 1,
        val rules: List<ProactiveRule> = emptyList(),
        val pending: List<ProactivePendingEvent> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()
    private var document = loadDocument()
    private val _rules = MutableStateFlow(document.rules)
    private val _changeVersion = MutableStateFlow(0L)

    val rules: StateFlow<List<ProactiveRule>> get() =
        runtimeClient?.get()?.takeUnless { it.isOwner }?.proactiveRules ?: _rules.asStateFlow()

    fun ownerRules(): List<ProactiveRule> = synchronized(lock) { document.rules }

    fun changeVersion(): StateFlow<Long> = _changeVersion.asStateFlow()

    fun upsert(rule: ProactiveRule) = synchronized(lock) {
        val normalized = rule.copy(
            title = rule.title.trim(),
            instruction = rule.instruction.trim(),
            packageFilter = rule.packageFilter.trim(),
            keyword = rule.keyword.trim(),
            excludeKeyword = rule.excludeKeyword.trim(),
            networkNameFilter = rule.networkNameFilter.trim(),
            deviceNameFilter = rule.deviceNameFilter.trim(),
            timeOfDay = rule.timeOfDay.trim(),
            updatedAtMs = maxOf(rule.updatedAtMs, System.currentTimeMillis())
        )
        val existing = document.rules.firstOrNull { it.id == normalized.id }
        val saved = normalized.copy(createdAtMs = existing?.createdAtMs ?: normalized.createdAtMs)
        document = document.copy(
            rules = (document.rules.filterNot { it.id == saved.id } + saved).sortedBy(ProactiveRule::createdAtMs)
        )
        persistLocked()
        saved
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        if (document.rules.none { it.id == id }) return@synchronized false
        document = document.copy(
            rules = document.rules.filterNot { it.id == id },
            pending = document.pending.filterNot { it.ruleId == id }
        )
        persistLocked()
        true
    }

    fun setEnabled(id: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean =
        synchronized(lock) {
            val current = document.rules.firstOrNull { it.id == id } ?: return@synchronized false
            val updated = current.copy(enabled = enabled, updatedAtMs = nowMs)
            document = document.copy(rules = document.rules.map { if (it.id == id) updated else it })
            persistLocked()
            true
        }

    fun recordTriggered(id: String, nowMs: Long = System.currentTimeMillis()): ProactiveRule? =
        synchronized(lock) {
            val current = document.rules.firstOrNull { it.id == id } ?: return@synchronized null
            val updated = current.copy(
                lastTriggeredAtMs = nowMs,
                triggerCount = current.triggerCount + 1L,
                updatedAtMs = nowMs
            )
            document = document.copy(rules = document.rules.map { if (it.id == id) updated else it })
            persistLocked()
            updated
        }

    fun enqueue(rule: ProactiveRule, source: String, eventTitle: String, eventContent: String,
                fingerprint: String, nowMs: Long = System.currentTimeMillis()): ProactivePendingEvent? =
        synchronized(lock) {
            if (rule.id !in document.rules.map(ProactiveRule::id) || !rule.enabled) return@synchronized null
            if (document.pending.any { it.fingerprint == fingerprint }) return@synchronized null
            val event = ProactivePendingEvent(
                id = UUID.randomUUID().toString(),
                ruleId = rule.id,
                ruleTitle = rule.title,
                instruction = rule.instruction,
                source = source.take(120),
                eventTitle = eventTitle.take(500),
                eventContent = eventContent.take(2_000),
                fingerprint = fingerprint.take(300),
                occurredAtMs = nowMs,
                queuedAtMs = nowMs
            )
            document = document.copy(pending = (document.pending + event).takeLast(64))
            persistLocked()
            event
        }

    fun recoverInterrupted(): Int = synchronized(lock) {
        var count = 0
        val recovered = document.pending.map {
            if (it.state == ProactivePendingState.RUNNING) {
                count += 1
                it.copy(state = ProactivePendingState.QUEUED)
            } else it
        }
        if (count > 0) {
            document = document.copy(pending = recovered)
            persistLocked()
        }
        count
    }

    fun claimNext(nowMs: Long = System.currentTimeMillis()): ProactivePendingEvent? = synchronized(lock) {
        val next = document.pending.asSequence()
            .filter { it.state == ProactivePendingState.QUEUED }
            .sortedBy(ProactivePendingEvent::queuedAtMs)
            .firstOrNull() ?: return@synchronized null
        val claimed = next.copy(state = ProactivePendingState.RUNNING)
        document = document.copy(pending = document.pending.map { if (it.id == claimed.id) claimed else it })
        persistLocked()
        claimed
    }

    fun complete(id: String) = synchronized(lock) {
        val remaining = document.pending.filterNot { it.id == id }
        if (remaining.size != document.pending.size) {
            document = document.copy(pending = remaining)
            persistLocked()
        }
    }

    fun clearAll(): Int = synchronized(lock) {
        val count = document.rules.size
        if (count == 0 && document.pending.isEmpty()) return@synchronized 0
        document = document.copy(rules = emptyList(), pending = emptyList())
        persistLocked()
        count
    }

    private fun loadDocument(): Document = runCatching {
        fileManager.readFile(FILE_PATH)?.let { json.decodeFromString<Document>(it) }
    }.getOrNull() ?: Document()

    private fun persistLocked() {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
        _rules.value = document.rules
        _changeVersion.value += 1L
    }

    private companion object {
        const val FILE_PATH = "proactive/state.json"
    }
}

