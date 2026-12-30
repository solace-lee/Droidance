// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.evaluation

import com.droidance.core.agent.event.AgentEventEnvelope
import com.droidance.core.agent.event.AgentEventKind
import com.droidance.core.agent.event.SessionEvidenceProjector
import com.droidance.core.agent.event.TurnCompletedEventPayload
import com.droidance.core.agent.event.UserTextEventPayload
import kotlinx.serialization.json.Json

object TaskEvaluationTraceProjector {
    private val json = Json

    fun project(
        events: List<AgentEventEnvelope>,
        threadId: String,
        turnId: String,
        recordedAtMs: Long = System.currentTimeMillis()
    ): TaskEvaluationTrace? {
        val scoped = events.filter { it.threadId == threadId && it.turnId == turnId }
            .distinctBy(AgentEventEnvelope::eventId)
            .sortedBy(AgentEventEnvelope::sequence)
        if (scoped.isEmpty()) return null

        val user = scoped.firstOrNull { it.eventKind == AgentEventKind.USER_MESSAGE }
            ?.let { runCatching { json.decodeFromString<UserTextEventPayload>(it.payloadJson) }.getOrNull() }
            ?: return null
        val completionEvent = scoped.lastOrNull { it.eventKind == AgentEventKind.TURN_COMPLETED }
            ?: return null
        val completion = runCatching {
            json.decodeFromString<TurnCompletedEventPayload>(completionEvent.payloadJson)
        }.getOrNull() ?: return null

        val startedAt = scoped.firstOrNull { it.eventKind == AgentEventKind.TURN_STARTED }?.occurredAt
        val duration = completion.totalDurationMillis
            ?: startedAt?.let { (completionEvent.occurredAt - it).coerceAtLeast(0L) }

        val startedByCall = scoped.filter { it.eventKind == AgentEventKind.TOOL_STARTED && it.callId != null }
            .associateBy { it.callId }
        val tools = SessionEvidenceProjector.steps(scoped, threadId, turnId).map { step ->
            val startedAtMs = startedByCall[step.event.callId]?.occurredAt
            EvalToolExecution(
                name = step.call.name,
                executionStatus = step.result.executionStatus.name,
                evidenceStatus = step.result.evidenceStatus.name,
                verifiedSuccess = step.result.isVerifiedSuccess,
                diagnosticCode = step.result.diagnosticCode,
                durationMillis = startedAtMs?.let { (step.event.occurredAt - it).coerceAtLeast(0L) }
            )
        }
        return TaskEvaluationTrace(
            threadId = threadId,
            turnId = turnId,
            userRequest = user.text.take(MAX_PROMPT_CHARS),
            assistantReply = (completion.assistantReply ?: completion.systemNotice.orEmpty()).take(MAX_REPLY_CHARS),
            terminalStatus = completion.status,
            completionDiagnosticCode = completion.diagnosticCode,
            durationMillis = duration,
            tools = tools,
            recordedAtMs = recordedAtMs
        )
    }

    private const val MAX_PROMPT_CHARS = 4_000
    private const val MAX_REPLY_CHARS = 8_000
}
