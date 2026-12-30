// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration.mcp

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
enum class McpConnectionState {
    UNKNOWN,
    CONNECTED,
    ERROR
}

@Serializable
data class McpServerRecord(
    val id: String,
    val name: String,
    val url: String,
    val bearerToken: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val timeoutSeconds: Int = 30,
    val enabled: Boolean = true,
    val lastConnectionState: McpConnectionState = McpConnectionState.UNKNOWN,
    val lastError: String? = null,
    val lastCheckedAtMs: Long? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,95}"))) { "Invalid MCP server id" }
        require(name.isNotBlank() && name.length <= 64 && name.none(Char::isISOControl)) {
            "MCP server name must contain 1..64 printable characters"
        }
        require(url.length <= 2048) { "MCP server URL is too long" }
        val uri = runCatching { URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("Invalid MCP server URL")
        require(uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank()) {
            "MCP server URL must use http or https with a host"
        }
        require(uri.userInfo == null) { "MCP URL must not embed credentials" }
        require(bearerToken == null || (
            bearerToken.length <= 4096 && bearerToken.none { it == '\r' || it == '\n' }
            )) { "Invalid MCP bearer token" }
        require(timeoutSeconds in 5..60) { "MCP timeout must be between 5 and 60 seconds" }
        require(headers.size <= 16) { "Too many MCP custom headers" }
        headers.forEach { (key, value) ->
            require(key.matches(Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}"))) {
                "Invalid MCP header name"
            }
            require(key.lowercase() !in RESERVED_HEADERS) {
                "MCP header $key is managed by the client"
            }
            require(value.length <= 4096 && value.none { it == '\r' || it == '\n' }) {
                "Invalid MCP header value"
            }
        }
        require(lastError == null || lastError.length <= 500) { "MCP error message is too long" }
        require(createdAtMs >= 0L && updatedAtMs >= 0L) { "Invalid MCP timestamps" }
    }

    companion object {
        private val RESERVED_HEADERS = setOf(
            "host", "content-length", "transfer-encoding", "connection",
            "content-type", "accept", "authorization", "mcp-session-id",
            "mcp-protocol-version", "user-agent"
        )
    }
}

@Serializable
data class McpToolRecord(
    val serverId: String,
    val name: String,
    val description: String = "",
    val inputSchemaJson: String = "{}",
    val discoveredAtMs: Long = 0L,
    val approvalMode: McpToolApprovalMode = McpToolApprovalMode.TASK
) {
    init {
        require(serverId.isNotBlank()) { "MCP tool serverId cannot be blank" }
        require(name.matches(Regex("[A-Za-z0-9_.:-]{1,128}"))) { "Invalid MCP tool name" }
        require(description.length <= 2000) { "MCP tool description is too long" }
        require(inputSchemaJson.length <= 65_536) { "MCP tool schema is too long" }
        val schema = runCatching { Json.parseToJsonElement(inputSchemaJson) }.getOrNull()
        require(schema is JsonObject) { "MCP tool schema must be a JSON object" }
        require(discoveredAtMs >= 0L) { "Invalid MCP tool timestamp" }
    }
}

@Serializable
enum class McpToolApprovalMode {
    TASK,
    ONCE,
    BLOCK
}

@Serializable
data class McpRegistryState(
    val schemaVersion: Int = 1,
    val servers: List<McpServerRecord> = emptyList(),
    val tools: List<McpToolRecord> = emptyList()
) {
    init {
        require(schemaVersion == 1) { "Unsupported MCP registry schema version: $schemaVersion" }
        require(servers.map(McpServerRecord::id).distinct().size == servers.size) {
            "MCP server ids must be unique"
        }
        require(tools.map { it.serverId to it.name }.distinct().size == tools.size) {
            "MCP tools must be unique per server"
        }
    }
}

data class McpDiscoveryResult(
    val protocolVersion: String,
    val tools: List<McpToolRecord>
)

data class McpCallOutput(
    val text: String,
    val isError: Boolean,
    val structuredContent: String? = null
)

open class McpException(
    message: String,
    val code: String
) : Exception(message)

class McpProtocolException(message: String) : McpException(message, "MCP_PROTOCOL_ERROR")

object McpRegistryReducer {
    fun upsertServer(
        state: McpRegistryState,
        server: McpServerRecord,
        nowMs: Long
    ): McpRegistryState {
        val existing = state.servers.firstOrNull { it.id == server.id }
        val normalized = server.copy(
            name = server.name.trim(),
            url = server.url.trim(),
            bearerToken = server.bearerToken?.trim()?.takeIf(String::isNotBlank),
            headers = server.headers
                .mapKeys { it.key.trim() }
                .mapValues { it.value.trim() }
                .filterValues(String::isNotBlank),
            createdAtMs = existing?.createdAtMs ?: server.createdAtMs.takeIf { it > 0L } ?: nowMs,
            updatedAtMs = nowMs
        )
        val endpointChanged = existing != null && (
            existing.url != normalized.url ||
                existing.bearerToken != normalized.bearerToken ||
                existing.headers != normalized.headers ||
                existing.enabled != normalized.enabled
            )
        val clean = if (endpointChanged || existing == null) {
            normalized.copy(
                lastConnectionState = McpConnectionState.UNKNOWN,
                lastError = null,
                lastCheckedAtMs = null
            )
        } else normalized
        val servers = state.servers.filterNot { it.id == clean.id } + clean
        val tools = if (endpointChanged) state.tools.filterNot { it.serverId == clean.id } else state.tools
        return state.copy(servers = servers.sortedBy { it.name.lowercase() }, tools = tools)
    }

    fun deleteServer(state: McpRegistryState, serverId: String): McpRegistryState =
        state.copy(
            servers = state.servers.filterNot { it.id == serverId },
            tools = state.tools.filterNot { it.serverId == serverId }
        )

    fun applyDiscovery(
        state: McpRegistryState,
        serverId: String,
        tools: List<McpToolRecord>,
        nowMs: Long
    ): McpRegistryState {
        val existingModes = state.tools
            .filter { it.serverId == serverId }
            .associate { it.name to it.approvalMode }
        return state.copy(
            servers = state.servers.map {
                if (it.id == serverId) it.copy(
                    lastConnectionState = McpConnectionState.CONNECTED,
                    lastError = null,
                    lastCheckedAtMs = nowMs,
                    updatedAtMs = nowMs
                ) else it
            },
            tools = state.tools.filterNot { it.serverId == serverId } + tools.map { tool ->
                tool.copy(approvalMode = existingModes[tool.name] ?: tool.approvalMode)
            }
        )
    }

    fun updateToolApprovalMode(
        state: McpRegistryState,
        serverId: String,
        toolName: String,
        mode: McpToolApprovalMode
    ): McpRegistryState = state.copy(
        tools = state.tools.map {
            if (it.serverId == serverId && it.name == toolName) {
                it.copy(approvalMode = mode)
            } else it
        }
    )

    fun applyFailure(
        state: McpRegistryState,
        serverId: String,
        message: String,
        nowMs: Long
    ): McpRegistryState = state.copy(
        servers = state.servers.map {
            if (it.id == serverId) it.copy(
                lastConnectionState = McpConnectionState.ERROR,
                lastError = message.take(500),
                lastCheckedAtMs = nowMs,
                updatedAtMs = nowMs
            ) else it
        }
    )
}
