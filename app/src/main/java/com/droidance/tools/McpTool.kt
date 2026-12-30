// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.config.RuleConfigManager
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import com.droidance.orchestration.mcp.McpException
import com.droidance.orchestration.mcp.McpRepository
import com.droidance.orchestration.mcp.McpToolApprovalMode
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Singleton
class McpTool @Inject constructor(
    private val repository: McpRepository,
    private val ruleConfigManager: RuleConfigManager
) : Tool {
    override val name = "mcp"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.SYSTEM
    override val definition: ToolDefinition
        get() = ToolDefinition(
            name = name,
            description = ruleConfigManager.readMarkdownSection("orchestration.md", "mcp_description"),
            parameters = linkedMapOf(
                "op" to ToolParameter(
                    "string",
                    "MCP gateway operation.",
                    true,
                    enumValues = listOf("list_servers", "list_tools", "call")
                ),
                "server_id" to ToolParameter("string", "Configured MCP server id.", false),
                "tool_name" to ToolParameter("string", "External MCP tool name for call.", false),
                "arguments" to ToolParameter(
                    "object",
                    "JSON object passed to the MCP tool.",
                    false,
                    properties = emptyMap(),
                    additionalProperties = true
                ),
                "refresh" to ToolParameter(
                    "boolean",
                    "Refresh tools/list from the server instead of using cached tools.",
                    false
                )
            )
        )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return ToolProtocolResult.invalidArguments()
        val op = input["op"]?.jsonPrimitive?.contentOrNull
            ?: return ToolProtocolResult.missingArgument("op")
        return try {
            when (op) {
                "list_servers" -> listServers()
                "list_tools" -> listTools(
                    serverId = optionalString(input, "server_id"),
                    refresh = optionalBoolean(input, "refresh") ?: false
                )
                "call" -> callTool(input)
                else -> ToolProtocolResult.invalidArgument("op", "unsupported_operation", op)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IllegalArgumentException) {
            ToolProtocolResult.invalidArgument("arguments", error.message.orEmpty().take(160))
        } catch (error: McpException) {
            ToolProtocolResult.notExecuted(
                code = error.code,
                retryable = error.code in RETRYABLE_CODES,
                details = buildJsonObject { put("message", error.message.orEmpty().take(300)) }
            )
        } catch (error: Exception) {
            ToolProtocolResult.failed("MCP_TOOL_FAILED", retryable = true, error)
        }
    }

    internal fun approvalOverride(arguments: String): ToolRiskPolicy.ApprovalOverride? {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull() ?: return null
        if (optionalString(input, "op") != "call") return null
        val serverId = optionalString(input, "server_id")?.takeIf(String::isNotBlank) ?: return null
        val toolName = optionalString(input, "tool_name")?.takeIf(String::isNotBlank) ?: return null
        val mode = repository.state.value.tools
            .firstOrNull { it.serverId == serverId && it.name == toolName }
            ?.approvalMode
            ?: McpToolApprovalMode.TASK
        val grantKey = "NETWORK:mcp:$serverId:$toolName"
        return when (mode) {
            McpToolApprovalMode.BLOCK -> ToolRiskPolicy.ApprovalOverride(
                blocked = true,
                grantKey = grantKey
            )
            McpToolApprovalMode.ONCE -> ToolRiskPolicy.ApprovalOverride(
                approvalScope = com.droidance.core.agent.safety.ToolApprovalScope.ONCE,
                grantKey = grantKey
            )
            McpToolApprovalMode.TASK -> ToolRiskPolicy.ApprovalOverride(
                approvalScope = com.droidance.core.agent.safety.ToolApprovalScope.TASK,
                grantKey = grantKey
            )
        }
    }

    private suspend fun listServers(): ToolExecutionResult {
        val state = repository.state.value
        val output = buildJsonObject {
            put("servers", JsonArray(state.servers.map { server ->
                buildJsonObject {
                    put("id", server.id)
                    put("name", server.name)
                    put("url", server.url)
                    put("enabled", server.enabled)
                    put("connection_state", server.lastConnectionState.name)
                    put("tool_count", state.tools.count { it.serverId == server.id })
                    server.lastError?.let { put("last_error", it) }
                }
            }))
        }
        return ToolProtocolResult.success(output.toString())
    }

    private suspend fun listTools(serverId: String?, refresh: Boolean): ToolExecutionResult {
        if (serverId != null && (refresh || repository.cachedTools(serverId).isEmpty())) {
            repository.discoverTools(serverId)
        }
        val tools = repository.cachedTools(serverId)
        val output = buildJsonObject {
            put("tools", JsonArray(tools.map { tool ->
                buildJsonObject {
                    put("server_id", tool.serverId)
                    put("name", tool.name)
                    put("description", tool.description)
                    put("input_schema", Json.parseToJsonElement(tool.inputSchemaJson))
                }
            }))
        }
        return ToolProtocolResult.success(output.toString())
    }

    private suspend fun callTool(input: JsonObject): ToolExecutionResult {
        val serverId = requiredString(input, "server_id")
        val toolName = requiredString(input, "tool_name")
        val rawArguments = input["arguments"]
        val arguments = when {
            rawArguments == null -> JsonObject(emptyMap())
            rawArguments is JsonObject -> rawArguments
            else -> return ToolProtocolResult.invalidArgument("arguments", "must_be_object")
        }
        if (repository.state.value.tools.firstOrNull {
                it.serverId == serverId && it.name == toolName
            }?.approvalMode == McpToolApprovalMode.BLOCK
        ) {
            return ToolProtocolResult.notExecuted("MCP_TOOL_BLOCKED", retryable = false)
        }
        val result = repository.callTool(serverId, toolName, arguments)
        val output = buildJsonObject {
            put("server_id", serverId)
            put("tool_name", toolName)
            put("is_error", result.isError)
            put("text", result.text)
            result.structuredContent?.let { put("structured_content", Json.parseToJsonElement(it)) }
            put("truncated", result.text.length >= com.droidance.orchestration.mcp.McpProtocol.MAX_RESULT_CHARS)
        }
        return ToolProtocolResult.success(output.toString()).copy(stateChanged = !result.isError)
    }

    private fun requiredString(input: JsonObject, key: String): String =
        optionalString(input, key)?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException("Missing $key")

    private fun optionalString(input: JsonObject, key: String): String? {
        val value = input[key] ?: return null
        if (value !is JsonPrimitive || !value.isString) {
            throw IllegalArgumentException("$key must be a string")
        }
        return value.contentOrNull
    }

    private fun optionalBoolean(input: JsonObject, key: String): Boolean? {
        val value = input[key] ?: return null
        return (value as? JsonPrimitive)?.booleanOrNull
            ?: throw IllegalArgumentException("$key must be a boolean")
    }

    private companion object {
        val RETRYABLE_CODES = setOf("MCP_CONNECTION_FAILED", "MCP_HTTP_ERROR")
    }
}
