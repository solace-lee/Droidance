// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import com.droidance.core.agent.evaluation.TaskEvaluationTrace
import com.droidance.memory.MarkdownFileManager
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class AutomationSuggestionStatus {
    PENDING,
    ACCEPTED,
    DISMISSED
}

@Serializable
data class AutomationSuggestion(
    val id: String,
    val title: String,
    val instruction: String,
    val occurrenceCount: Int,
    val firstSeenAtMs: Long,
    val lastSeenAtMs: Long,
    val status: AutomationSuggestionStatus = AutomationSuggestionStatus.PENDING,
    val dismissedAtCount: Int = 0
)

@Serializable
data class AutomationObservation(
    val key: String,
    val instruction: String,
    val occurrences: Int,
    val firstSeenAtMs: Long,
    val lastSeenAtMs: Long,
    val succeeded: Boolean
)

@Serializable
data class AutomationSuggestionDocument(
    val schemaVersion: Int = CURRENT_AUTOMATION_SUGGESTION_SCHEMA_VERSION,
    val observations: List<AutomationObservation> = emptyList(),
    val suggestions: List<AutomationSuggestion> = emptyList()
)

object AutomationSuggestionDetector {
    private val periodicCue = Regex("每天|每日|每周|每月|每次|每当|工作日|定时|定期|every\\s+(day|week|month)", RegexOption.IGNORE_CASE)
    private val oneOffCue = Regex("现在|马上|立刻|这一次|这次", RegexOption.IGNORE_CASE)
    private val memoryCue = Regex("^(记住|忘掉|忘记|删除记忆|remember|forget)", RegexOption.IGNORE_CASE)

    fun observe(
        document: AutomationSuggestionDocument,
        trace: TaskEvaluationTrace,
        nowMs: Long = System.currentTimeMillis()
    ): AutomationSuggestionDocument {
        val prompt = trace.userRequest.trim()
        if (prompt.length !in 6..260 || memoryCue.containsMatchIn(prompt)) return document
        if (trace.terminalStatus !in setOf("done", "direct_reply")) return document
        val key = normalizePrompt(prompt)
        if (key.isBlank() || oneOffCue.containsMatchIn(prompt)) return document
        val previous = document.observations.firstOrNull { it.key == key }
        val observation = if (previous == null) {
            AutomationObservation(key, prompt, 1, nowMs, nowMs, false)
        } else {
            previous.copy(
                instruction = prompt,
                occurrences = (previous.occurrences + 1).coerceAtMost(99),
                lastSeenAtMs = nowMs
            )
        }
        val observations = (document.observations.filterNot { it.key == key } + observation)
            .sortedByDescending(AutomationObservation::lastSeenAtMs)
            .take(MAX_OBSERVATIONS)
        val threshold = if (periodicCue.containsMatchIn(prompt)) 2 else 3
        if (observation.occurrences < threshold) {
            return document.copy(observations = observations)
        }
        val existing = document.suggestions.firstOrNull { it.instruction == observation.instruction }
        val suggestion = when {
            existing == null -> AutomationSuggestion(
                id = UUID.randomUUID().toString(),
                title = suggestionTitle(observation.instruction),
                instruction = observation.instruction,
                occurrenceCount = observation.occurrences,
                firstSeenAtMs = observation.firstSeenAtMs,
                lastSeenAtMs = observation.lastSeenAtMs
            )
            existing.status == AutomationSuggestionStatus.PENDING -> existing.copy(
                occurrenceCount = observation.occurrences,
                lastSeenAtMs = observation.lastSeenAtMs
            )
            existing.status == AutomationSuggestionStatus.DISMISSED &&
                observation.occurrences >= existing.dismissedAtCount + 3 -> existing.copy(
                occurrenceCount = observation.occurrences,
                lastSeenAtMs = observation.lastSeenAtMs,
                status = AutomationSuggestionStatus.PENDING
            )
            else -> existing
        }
        return document.copy(
            observations = observations,
            suggestions = (document.suggestions.filterNot { it.instruction == observation.instruction } + suggestion)
                .sortedByDescending(AutomationSuggestion::lastSeenAtMs)
                .take(MAX_SUGGESTIONS)
        )
    }

    private fun normalizePrompt(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[\\p{Punct}\\s]+"), " ")
        .trim()

    private fun suggestionTitle(instruction: String): String =
        instruction.replace(Regex("\\s+"), " ").trim().take(26).ifBlank { "Repeated task" }

    private const val MAX_OBSERVATIONS = 80
    private const val MAX_SUGGESTIONS = 24
}

@Singleton
class AutomationSuggestionStore @Inject constructor(
    private val fileManager: MarkdownFileManager
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()

    fun snapshot(): AutomationSuggestionDocument = synchronized(lock) { load() }

    fun observe(trace: TaskEvaluationTrace) = synchronized(lock) {
        val current = load()
        val next = AutomationSuggestionDetector.observe(current, trace)
        if (next != current) persist(next)
    }

    fun markAccepted(id: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val document = load()
        val next = document.copy(suggestions = document.suggestions.map {
            if (it.id == id) it.copy(status = AutomationSuggestionStatus.ACCEPTED, lastSeenAtMs = nowMs) else it
        })
        persist(next)
    }

    fun dismiss(id: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val document = load()
        val next = document.copy(suggestions = document.suggestions.map {
            if (it.id == id) it.copy(
                status = AutomationSuggestionStatus.DISMISSED,
                dismissedAtCount = it.occurrenceCount,
                lastSeenAtMs = nowMs
            ) else it
        })
        persist(next)
    }

    private fun load(): AutomationSuggestionDocument {
        val raw = fileManager.readFile(FILE_PATH).orEmpty()
        if (raw.isBlank()) return AutomationSuggestionDocument()
        return runCatching { json.decodeFromString<AutomationSuggestionDocument>(raw) }
            .getOrElse { AutomationSuggestionDocument() }
    }

    private fun persist(document: AutomationSuggestionDocument) {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
    }

    private companion object {
        const val FILE_PATH = "automation/suggestions.json"
    }
}

const val CURRENT_AUTOMATION_SUGGESTION_SCHEMA_VERSION = 1
