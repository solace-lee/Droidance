// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration.mcp

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

object McpProtocol {
    const val LATEST_PROTOCOL_VERSION = "2025-03-26"
    const val MAX_RESULT_CHARS = 32_000

    fun initializeRequest(id: Int): JsonObject = request(
        id = id,
        method = "initialize",
        params = buildJsonObject {
            put("protocolVersion", LATEST_PROTOCOL_VERSION)
            put("capabilities", buildJsonObject {})
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", "Droidance")
                    put("version", com.droidance.BuildConfig.VERSION_NAME)
                }
            )
        }
    )

    fun initializedNotification(): JsonObject = notification("notifications/initialized")

    fun listToolsRequest(id: Int): JsonObject = request(id, "tools/list", buildJsonObject {})

    fun callToolRequest(id: Int, name: String, arguments: JsonObject): JsonObject =
        request(
            id = id,
            method = "tools/call",
            params = buildJsonObject {
                put("name", name)
                put("arguments", arguments)
            }
        )

    fun request(id: Int, method: String, params: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        put("params", params)
    }

    fun notification(method: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
    }

    fun result(body: String, contentType: String?, expectedId: Int?): JsonObject? {
        if (body.isBlank()) return null
        val message = selectMessage(body, contentType, expectedId) ?: return null
        val error = message["error"] as? JsonObject
        if (error != null) {
            val code = (error["code"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val detail = (error["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            throw McpProtocolException("MCP JSON-RPC error ${code.take(16)}: ${detail.take(240)}")
        }
        expectedId?.let { id ->
            val responseId = (message["id"] as? JsonPrimitive)?.contentOrNull
            if (responseId != id.toString()) {
                throw McpProtocolException("MCP response id did not match request $id")
            }
        }
        return message["result"] as? JsonObject
            ?: throw McpProtocolException("MCP response did not contain a result object")
    }

    fun matchesResponseId(payload: String, expectedId: Int): Boolean = runCatching {
        flattenMessages(Json.parseToJsonElement(payload)).any { message ->
            (message["id"] as? JsonPrimitive)?.contentOrNull == expectedId.toString()
        }
    }.getOrDefault(false)

    fun protocolVersion(initializeResult: JsonObject): String =
        (initializeResult["protocolVersion"] as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) }
            ?: LATEST_PROTOCOL_VERSION

    fun parseTools(
        serverId: String,
        listToolsResult: JsonObject,
        nowMs: Long
    ): List<McpToolRecord> {
        val array = listToolsResult["tools"] as? JsonArray
            ?: throw McpProtocolException("tools/list result is missing the tools array")
        return array.mapNotNull { element ->
            val tool = element as? JsonObject ?: return@mapNotNull null
            val name = (tool["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.matches(Regex("[A-Za-z0-9_.:-]{1,128}")) }
                ?: return@mapNotNull null
            val description = (tool["description"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(2000)
            val schema = tool["inputSchema"] as? JsonObject ?: buildJsonObject {}
            McpToolRecord(
                serverId = serverId,
                name = name,
                description = description,
                inputSchemaJson = Json.encodeToString(schema).take(65_536),
                discoveredAtMs = nowMs
            )
        }.distinctBy { it.name }
    }

    fun parseCallResult(result: JsonObject): McpCallOutput {
        val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull ?: false
        val content = result["content"] as? JsonArray
        val text = buildList {
            content.orEmpty().forEach { element ->
                val item = element as? JsonObject ?: return@forEach
                when ((item["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (item["text"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                        ?.let(::add)
                    "image", "audio" -> add("[${(item["type"] as? JsonPrimitive)?.contentOrNull} content omitted]")
                    "resource" -> add("[embedded resource]")
                    "resource_link" -> (item["uri"] as? JsonPrimitive)?.contentOrNull
                        ?.let { add("Resource: $it") }
                }
            }
        }.joinToString("\n")
        val structured = result["structuredContent"]?.takeUnless { it is JsonNull }
            ?.let { Json.encodeToString(it) }
        val output = text.ifBlank { structured.orEmpty() }.ifBlank { result.toString() }
        return McpCallOutput(
            text = output.take(MAX_RESULT_CHARS),
            isError = isError,
            structuredContent = structured?.take(MAX_RESULT_CHARS)
        )
    }

    private fun selectMessage(body: String, contentType: String?, expectedId: Int?): JsonObject? {
        val candidates = if (contentType?.lowercase()?.contains("text/event-stream") == true ||
            body.trimStart().startsWith("event:") ||
            body.contains("\ndata:")
        ) {
            sseDataPayloads(body)
        } else {
            listOf(body)
        }
        val decoded = candidates.mapNotNull { payload ->
            runCatching { Json.parseToJsonElement(payload) }.getOrNull()?.let(::flattenMessages)
        }.flatten()
        if (expectedId == null) return decoded.lastOrNull()
        return decoded.firstOrNull { message ->
            (message["id"] as? JsonPrimitive)?.contentOrNull == expectedId.toString()
        } ?: decoded.firstOrNull { message ->
            message["method"] == null && message["result"] != null
        } ?: throw McpProtocolException("MCP response for request $expectedId was not found")
    }

    private fun flattenMessages(element: kotlinx.serialization.json.JsonElement): List<JsonObject> = when (element) {
        is JsonObject -> listOf(element)
        is JsonArray -> element.mapNotNull { it as? JsonObject }
        else -> emptyList()
    }

    private fun sseDataPayloads(body: String): List<String> {
        val normalized = body.replace("\r\n", "\n").replace('\r', '\n')
        return normalized.split(Regex("\n\n+")).mapNotNull { event ->
            val data = event.lines()
                .mapNotNull { line ->
                    if (!line.startsWith("data:")) null
                    else line.removePrefix("data:").removePrefix(" ")
                }
                .joinToString("\n")
                .trim()
            data.takeIf(String::isNotBlank)
        }
    }
}
