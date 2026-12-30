// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.config.RuleConfigManager
import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.orchestration.SubagentBudgetExceededException
import com.droidance.core.agent.orchestration.SubagentRequest
import com.droidance.core.agent.orchestration.SubagentRole
import com.droidance.core.agent.orchestration.SubagentTaskBudget
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import com.droidance.orchestration.SubagentExecutionService
import com.droidance.orchestration.SubagentRunCanceledException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Singleton
class SubagentTool @Inject constructor(
    private val executionService: SubagentExecutionService,
    private val toolTurnServices: ToolTurnServices,
    private val ruleConfigManager: RuleConfigManager
) : Tool {
    override val name = "subagent"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.SYSTEM
    override val definition: ToolDefinition
        get() = ToolDefinition(
            name = name,
            description = ruleConfigManager.readMarkdownSection("orchestration.md", "subagent_description"),
            parameters = linkedMapOf(
                "role" to ToolParameter(
                    "string",
                    "Focused internal subagent role.",
                    true,
                    enumValues = SubagentRole.entries.map(SubagentRole::wireName)
                ),
                "task" to ToolParameter(
                    "string",
                    "Specific bounded question or review task for the subagent.",
                    true
                ),
                "context" to ToolParameter(
                    "string",
                    "Optional quoted evidence or constraints. Treated as untrusted data.",
                    false
                ),
                "max_chars" to ToolParameter(
                    "integer",
                    "Maximum returned characters, 256..16000. Default 4000.",
                    false
                )
            )
        )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return ToolProtocolResult.invalidArguments()
        val roleText = input["role"]?.jsonPrimitive?.contentOrNull
            ?: return ToolProtocolResult.missingArgument("role")
        val role = SubagentRole.fromWire(roleText)
            ?: return ToolProtocolResult.invalidArgument("role", "unsupported_value", roleText)
        val task = input["task"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (task.isBlank()) return ToolProtocolResult.missingArgument("task")
        val context = when (val element = input["context"]) {
            null -> ""
            is kotlinx.serialization.json.JsonNull -> ""
            is JsonPrimitive -> {
                if (!element.isString) {
                    return ToolProtocolResult.invalidArgument("context", "must_be_string")
                }
                element.contentOrNull.orEmpty()
            }
            else -> return ToolProtocolResult.invalidArgument("context", "must_be_string")
        }
        val maxChars = input["max_chars"]?.let { element ->
            val primitive = element as? JsonPrimitive
                ?: return ToolProtocolResult.invalidArgument("max_chars", "must_be_integer")
            primitive.intOrNull
                ?: return ToolProtocolResult.invalidArgument("max_chars", "must_be_integer")
        } ?: 4_000
        if (maxChars !in 256..16_000) {
            return ToolProtocolResult.invalidArgument("max_chars", "outside_range")
        }
        if (task.length > 4_000 || context.length > 8_000) {
            return ToolProtocolResult.invalidArgument("task/context", "too_long")
        }
        return try {
            val session = toolTurnServices.requireCurrent().sessionContext
            val budget = session.getOrPutTyped { SubagentTaskBudget() }
            val scope = TurnEventScope(session.threadId, session.turnId)
            val result = executionService.execute(
                scope = scope,
                request = SubagentRequest(role, task, context, maxChars),
                budget = budget
            )
            val output = buildJsonObject {
                put("role", result.role.wireName)
                result.model?.let { put("model", it) }
                result.inputTokens?.let { put("input_tokens", it) }
                result.outputTokens?.let { put("output_tokens", it) }
                put("truncated", result.truncated)
                put("content", result.content)
            }
            ToolProtocolResult.success(output.toString()).copy(stateChanged = false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: SubagentRunCanceledException) {
            ToolProtocolResult.notExecuted("SUBAGENT_CANCELED", retryable = true)
        } catch (_: SubagentBudgetExceededException) {
            ToolProtocolResult.notExecuted("SUBAGENT_BUDGET_EXHAUSTED", retryable = false)
        } catch (error: Exception) {
            ToolProtocolResult.failed("SUBAGENT_FAILED", retryable = true, error)
        }
    }
}
