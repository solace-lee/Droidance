// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.orchestration

import kotlinx.serialization.Serializable

@Serializable
enum class SubagentRunStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELED,
    BUDGET_EXHAUSTED
}

@Serializable
enum class SubagentRunTrigger {
    TOOL,
    MANUAL_RETRY
}

@Serializable
data class SubagentRunRecord(
    val id: String,
    val threadId: String? = null,
    val turnId: String? = null,
    val role: SubagentRole,
    val trigger: SubagentRunTrigger = SubagentRunTrigger.TOOL,
    val status: SubagentRunStatus,
    val task: String,
    val maxChars: Int,
    val startedAtMs: Long,
    val completedAtMs: Long? = null,
    val model: String? = null,
    val content: String? = null,
    val truncated: Boolean = false,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val error: String? = null
) {
    init {
        require(id.isNotBlank()) { "Subagent run id cannot be blank" }
        require(task.isNotBlank() && task.length <= 4_000) { "Invalid subagent run task" }
        require(maxChars in 256..16_000) { "Invalid subagent run maxChars" }
        require(startedAtMs >= 0L) { "Invalid subagent run start time" }
        require(completedAtMs == null || completedAtMs >= startedAtMs) {
            "Subagent run completion cannot precede its start"
        }
        require(content == null || content.length <= 16_001) { "Subagent run content is too long" }
        require(error == null || error.length <= 500) { "Subagent run error is too long" }
        require(model == null || model.length <= 200) { "Subagent run model is too long" }
        require(inputTokens == null || inputTokens >= 0) { "Invalid subagent input token count" }
        require(outputTokens == null || outputTokens >= 0) { "Invalid subagent output token count" }
    }
}

@Serializable
data class SubagentRunState(
    val schemaVersion: Int = 1,
    val runs: List<SubagentRunRecord> = emptyList()
) {
    init {
        require(schemaVersion == 1) { "Unsupported subagent run schema version: $schemaVersion" }
        require(runs.map(SubagentRunRecord::id).distinct().size == runs.size) {
            "Subagent run ids must be unique"
        }
    }
}

object SubagentRunReducer {
    fun start(state: SubagentRunState, record: SubagentRunRecord): SubagentRunState = state.copy(
        runs = (state.runs.filterNot { it.id == record.id } + record)
            .sortedByDescending { it.startedAtMs }
            .take(MAX_RETAINED_SUBAGENT_RUNS)
    )

    fun succeed(
        state: SubagentRunState,
        id: String,
        result: SubagentResult,
        completedAtMs: Long
    ): SubagentRunState = update(state, id) { record ->
        record.copy(
            status = SubagentRunStatus.SUCCEEDED,
            completedAtMs = completedAtMs.coerceAtLeast(record.startedAtMs),
            model = result.model,
            content = result.content,
            truncated = result.truncated,
            inputTokens = result.inputTokens,
            outputTokens = result.outputTokens,
            error = null
        )
    }

    fun fail(
        state: SubagentRunState,
        id: String,
        message: String,
        completedAtMs: Long,
        budgetExhausted: Boolean = false
    ): SubagentRunState = update(state, id) { record ->
        record.copy(
            status = if (budgetExhausted) {
                SubagentRunStatus.BUDGET_EXHAUSTED
            } else {
                SubagentRunStatus.FAILED
            },
            completedAtMs = completedAtMs.coerceAtLeast(record.startedAtMs),
            error = message.take(500)
        )
    }

    fun cancel(
        state: SubagentRunState,
        id: String,
        completedAtMs: Long,
        reason: String = "Canceled by user"
    ): SubagentRunState = update(state, id) { record ->
        if (record.status != SubagentRunStatus.RUNNING) {
            record
        } else {
            record.copy(
                status = SubagentRunStatus.CANCELED,
                completedAtMs = completedAtMs.coerceAtLeast(record.startedAtMs),
                error = reason.take(500)
            )
        }
    }

    fun recoverInterrupted(state: SubagentRunState, nowMs: Long): SubagentRunState =
        state.copy(
            runs = state.runs.map { record ->
                if (record.status == SubagentRunStatus.RUNNING) {
                    record.copy(
                        status = SubagentRunStatus.CANCELED,
                        completedAtMs = nowMs.coerceAtLeast(record.startedAtMs),
                        error = "Interrupted by process restart"
                    )
                } else record
            }
        )

    private fun update(
        state: SubagentRunState,
        id: String,
        transform: (SubagentRunRecord) -> SubagentRunRecord
    ): SubagentRunState = state.copy(
        runs = state.runs.map { if (it.id == id) transform(it) else it }
            .sortedByDescending { it.startedAtMs }
    )

    const val MAX_RETAINED_SUBAGENT_RUNS = 100
}
