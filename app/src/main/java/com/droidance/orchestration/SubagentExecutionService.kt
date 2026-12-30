// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration

import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.orchestration.SubagentBudgetExceededException
import com.droidance.core.agent.orchestration.SubagentCoordinator
import com.droidance.core.agent.orchestration.SubagentModelCompletion
import com.droidance.core.agent.orchestration.SubagentModelPort
import com.droidance.core.agent.orchestration.SubagentRequest
import com.droidance.core.agent.orchestration.SubagentResult
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.core.agent.orchestration.SubagentRunTrigger
import com.droidance.core.agent.orchestration.SubagentTaskBudget
import com.droidance.core.model.llm.LLMRouter
import com.droidance.core.model.llm.models.ChatMessage
import com.droidance.core.model.llm.models.LLMStreamEvent
import com.droidance.core.model.llm.models.ReasoningEffort
import com.droidance.core.model.llm.models.Role
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SubagentRunCanceledException(
    val runId: String
) : Exception("Subagent run was canceled")

@Singleton
class SubagentExecutionService @Inject constructor(
    private val llmRouter: LLMRouter,
    private val repository: SubagentRunRepository
) {
    private val modelMutex = Mutex()

    suspend fun execute(
        scope: TurnEventScope?,
        request: SubagentRequest,
        budget: SubagentTaskBudget,
        trigger: SubagentRunTrigger = SubagentRunTrigger.TOOL
    ): SubagentResult {
        val runId = repository.start(
            scope = scope,
            role = request.role,
            task = request.task,
            maxChars = request.maxChars,
            trigger = trigger
        )
        return coroutineScope {
            val job = async {
                modelMutex.withLock {
                    SubagentCoordinator.execute(request, budget, modelPort())
                }
            }
            repository.registerJob(runId, job)
            try {
                val result = job.await()
                repository.succeed(runId, result)
                result
            } catch (cancel: CancellationException) {
                if (!coroutineContext.isActive) {
                    withContext(NonCancellable) {
                        repository.cancelWithReason(runId, "Task canceled")
                    }
                    throw cancel
                }
                repository.cancelWithReason(runId, "Canceled by user")
                throw SubagentRunCanceledException(runId)
            } catch (exhausted: SubagentBudgetExceededException) {
                repository.fail(runId, exhausted, budgetExhausted = true)
                throw exhausted
            } catch (error: Throwable) {
                repository.fail(runId, error)
                throw error
            } finally {
                repository.unregisterJob(runId, job)
            }
        }
    }

    suspend fun retry(record: SubagentRunRecord): SubagentResult {
        val scope = record.threadId?.takeIf(String::isNotBlank)?.let { threadId ->
            record.turnId?.takeIf(String::isNotBlank)?.let { turnId ->
                TurnEventScope(threadId, turnId)
            }
        }
        return execute(
            scope = scope,
            request = SubagentRequest(
                role = record.role,
                task = record.task,
                maxChars = record.maxChars
            ),
            budget = SubagentTaskBudget(maxCalls = 1),
            trigger = SubagentRunTrigger.MANUAL_RETRY
        )
    }

    private fun modelPort(): SubagentModelPort = SubagentModelPort { _, systemPrompt, userPrompt ->
        val content = StringBuilder()
        var model: String? = null
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        llmRouter.streamChat(
            messages = listOf(ChatMessage(Role.USER, userPrompt)),
            tools = emptyList(),
            systemPrompt = systemPrompt,
            hasImage = false,
            enableComputerTool = false,
            maxOutputTokens = 2_048,
            requestTimeoutMs = 120_000,
            isolatedContext = true,
            reasoningEffort = ReasoningEffort.DEFAULT
        ).collect { event ->
            when (event) {
                is LLMStreamEvent.Content -> content.append(event.text)
                is LLMStreamEvent.ResponseMetadata -> {
                    event.returnedModel?.takeIf(String::isNotBlank)?.let { model = it }
                    event.inputTokens?.let { inputTokens = it }
                    event.outputTokens?.let { outputTokens = it }
                }
                else -> Unit
            }
        }
        SubagentModelCompletion(content.toString(), model, inputTokens, outputTokens)
    }
}
