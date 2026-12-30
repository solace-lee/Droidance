// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.templates

import kotlinx.serialization.Serializable

private val PLACEHOLDER_KEY = Regex("[^\\s{}]{1,32}")
private val PLACEHOLDER_REF = Regex("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}")

@Serializable
data class TaskTemplateParameter(
    val key: String,
    val label: String = key,
    val description: String = "",
    val required: Boolean = true,
    val defaultValue: String = ""
) {
    init {
        require(key.matches(PLACEHOLDER_KEY)) { "Invalid template parameter key: $key" }
        require(label.isNotBlank() && label.length <= 64) { "Invalid template parameter label" }
        require(description.length <= 240) { "Template parameter description is too long" }
        require(defaultValue.length <= 2_000) { "Template parameter default is too long" }
    }
}

@Serializable
data class TaskTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val promptTemplate: String,
    val parameters: List<TaskTemplateParameter> = emptyList(),
    val pinned: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val lastUsedAtMs: Long? = null,
    val useCount: Int = 0
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,95}"))) { "Invalid template id" }
        require(name.isNotBlank() && name.length <= 64) { "Invalid template name" }
        require(description.length <= 300) { "Template description is too long" }
        require(promptTemplate.isNotBlank() && promptTemplate.length <= 12_000) {
            "Invalid template prompt"
        }
        require(parameters.map(TaskTemplateParameter::key).distinct().size == parameters.size) {
            "Template parameter keys must be unique"
        }
        require(createdAtMs >= 0L && updatedAtMs >= 0L && useCount >= 0) {
            "Invalid template timestamps or usage count"
        }
    }
}

@Serializable
data class TaskTemplateState(
    val schemaVersion: Int = 1,
    val templates: List<TaskTemplate> = emptyList()
) {
    init {
        require(schemaVersion == 1) { "Unsupported task template schema version: $schemaVersion" }
        require(templates.map(TaskTemplate::id).distinct().size == templates.size) {
            "Template ids must be unique"
        }
    }
}

object TaskTemplateReducer {
    fun upsert(
        state: TaskTemplateState,
        candidate: TaskTemplate,
        nowMs: Long
    ): TaskTemplateState {
        val existing = state.templates.firstOrNull { it.id == candidate.id }
        val normalized = normalize(candidate, existing, nowMs)
        return state.copy(
            templates = (state.templates.filterNot { it.id == normalized.id } + normalized)
                .sortedWith(templateOrder())
        )
    }

    fun delete(state: TaskTemplateState, id: String): TaskTemplateState =
        state.copy(templates = state.templates.filterNot { it.id == id })

    fun setPinned(
        state: TaskTemplateState,
        id: String,
        pinned: Boolean,
        nowMs: Long
    ): TaskTemplateState = state.copy(
        templates = state.templates.map {
            if (it.id == id) it.copy(pinned = pinned, updatedAtMs = nowMs) else it
        }.sortedWith(templateOrder())
    )

    fun recordUse(
        state: TaskTemplateState,
        id: String,
        nowMs: Long
    ): TaskTemplateState = state.copy(
        templates = state.templates.map {
            if (it.id == id) {
                it.copy(
                    lastUsedAtMs = nowMs,
                    useCount = it.useCount + 1,
                    updatedAtMs = it.updatedAtMs.coerceAtLeast(0L)
                )
            } else it
        }.sortedWith(templateOrder())
    )

    fun render(
        template: TaskTemplate,
        values: Map<String, String>
    ): Result<String> = runCatching {
        val rendered = PLACEHOLDER_REF.replace(template.promptTemplate) { match ->
            val key = match.groupValues[1]
            val parameter = template.parameters.firstOrNull { it.key == key }
                ?: TaskTemplateParameter(key)
            val selected = values[key]?.trim()?.takeIf(String::isNotEmpty)
                ?: parameter.defaultValue.trim().takeIf(String::isNotEmpty)
            if (selected == null) {
                if (parameter.required) error("Missing required parameter: $key")
                ""
            } else selected
        }
        require(rendered.isNotBlank()) { "Rendered prompt is empty" }
        require(rendered.length <= 12_000) { "Rendered prompt is too long" }
        rendered
    }

    fun placeholderKeys(promptTemplate: String): List<String> =
        PLACEHOLDER_REF.findAll(promptTemplate)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

    fun ordered(templates: List<TaskTemplate>, limit: Int = 6): List<TaskTemplate> =
        templates.sortedWith(templateOrder()).take(limit.coerceAtLeast(0))

    private fun normalize(
        candidate: TaskTemplate,
        existing: TaskTemplate?,
        nowMs: Long
    ): TaskTemplate {
        val keys = placeholderKeys(candidate.promptTemplate)
        val existingByName = candidate.parameters.associateBy { it.key }
        val parameters = keys.map { key ->
            existingByName[key] ?: TaskTemplateParameter(key)
        }
        return candidate.copy(
            name = candidate.name.trim(),
            description = candidate.description.trim(),
            promptTemplate = candidate.promptTemplate.trim(),
            parameters = parameters,
            createdAtMs = existing?.createdAtMs ?: candidate.createdAtMs.takeIf { it > 0L } ?: nowMs,
            updatedAtMs = nowMs,
            lastUsedAtMs = candidate.lastUsedAtMs ?: existing?.lastUsedAtMs,
            useCount = existing?.useCount ?: candidate.useCount
        )
    }

    private fun templateOrder(): Comparator<TaskTemplate> =
        compareByDescending<TaskTemplate> { it.pinned }
            .thenByDescending { it.lastUsedAtMs ?: 0L }
            .thenByDescending { it.useCount }
            .thenByDescending { it.updatedAtMs }
            .thenBy { it.name.lowercase() }

}
