// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration.mcp

import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

@Singleton
class McpClient @Inject constructor(
    private val httpClient: OkHttpClient
) {
    private data class Session(
        val protocolVersion: String,
        val sessionId: String?
    )

    private data class RawResponse(
        val status: Int,
        val body: String,
        val contentType: String?,
        val sessionId: String?
    )

    suspend fun listTools(server: McpServerRecord): McpDiscoveryResult = withContext(Dispatchers.IO) {
        val session = initialize(server)
        val response = post(
            server = server,
            session = session,
            payload = McpProtocol.listToolsRequest(2),
            expectedId = 2
        )
        val result = McpProtocol.result(response.body, response.contentType, expectedId = 2)
            ?: throw McpProtocolException("MCP tools/list returned an empty response")
        McpDiscoveryResult(
            protocolVersion = session.protocolVersion,
            tools = McpProtocol.parseTools(server.id, result, System.currentTimeMillis())
        )
    }

    suspend fun callTool(
        server: McpServerRecord,
        toolName: String,
        arguments: JsonObject
    ): McpCallOutput = withContext(Dispatchers.IO) {
        val session = initialize(server)
        val response = post(
            server = server,
            session = session,
            payload = McpProtocol.callToolRequest(3, toolName, arguments),
            expectedId = 3
        )
        val result = McpProtocol.result(response.body, response.contentType, expectedId = 3)
            ?: throw McpProtocolException("MCP tools/call returned an empty response")
        McpProtocol.parseCallResult(result)
    }

    private suspend fun initialize(server: McpServerRecord): Session {
        val client = networkClient(server)
        val initialize = post(
            server = server,
            session = null,
            payload = McpProtocol.initializeRequest(1),
            expectedId = 1,
            client = client
        )
        val result = McpProtocol.result(initialize.body, initialize.contentType, expectedId = 1)
            ?: throw McpProtocolException("MCP initialize returned an empty response")
        val session = Session(
            protocolVersion = McpProtocol.protocolVersion(result),
            sessionId = initialize.sessionId
        )
        post(
            server = server,
            session = session,
            payload = McpProtocol.initializedNotification(),
            expectedId = null,
            client = client,
            allowEmpty = true
        )
        return session
    }

    private suspend fun post(
        server: McpServerRecord,
        session: Session?,
        payload: JsonObject,
        expectedId: Int?,
        client: OkHttpClient = networkClient(server),
        allowEmpty: Boolean = false
    ): RawResponse {
        val body = Json.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE)
        val builder = Request.Builder()
            .url(server.url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("User-Agent", "Droidance/${com.droidance.BuildConfig.VERSION_NAME}")
            .post(body)
        server.bearerToken?.takeIf(String::isNotBlank)?.let {
            builder.header("Authorization", "Bearer $it")
        }
        server.headers.toSortedMap().forEach { (key, value) -> builder.header(key, value) }
        session?.sessionId?.takeIf(String::isNotBlank)?.let {
            builder.header("Mcp-Session-Id", it)
        }
        session?.protocolVersion?.takeIf(String::isNotBlank)?.let {
            builder.header("MCP-Protocol-Version", it)
        }
        val call = client.newCall(builder.build())
        val response = try {
            call.await()
        } catch (error: IOException) {
            throw McpException("MCP connection failed: ${error.message.orEmpty().take(200)}", "MCP_CONNECTION_FAILED")
        }
        val raw = response.use {
            val contentType = it.header("Content-Type")
            val responseBody = runCatching {
                if (contentType?.lowercase()?.contains("text/event-stream") == true && expectedId != null) {
                    readSseUntilResponse(it, expectedId)
                } else {
                    it.body?.string().orEmpty()
                }
            }.getOrDefault("")
            RawResponse(
                status = it.code,
                body = responseBody.take(1_000_000),
                contentType = contentType,
                sessionId = it.header("Mcp-Session-Id")
            )
        }
        if (raw.status !in 200..299) {
            val detail = runCatching {
                val obj = Json.parseToJsonElement(raw.body).jsonObject
                (obj["error"] as? JsonObject)?.get("message")?.let { it as? JsonPrimitive }?.contentOrNull
                    ?: (obj["message"] as? JsonPrimitive)?.contentOrNull
            }.getOrNull().orEmpty()
            throw McpException(
                "MCP HTTP ${raw.status}: ${detail.take(240).ifBlank { raw.body.take(120) }}",
                "MCP_HTTP_ERROR"
            )
        }
        if ((raw.status == 202 || raw.status == 204 || raw.body.isBlank()) && allowEmpty) {
            return raw
        }
        if (expectedId != null && raw.body.isBlank()) {
            throw McpProtocolException("MCP server returned an empty response for request $expectedId")
        }
        return raw
    }

    private fun readSseUntilResponse(response: Response, expectedId: Int): String {
        val source = response.body?.source() ?: return ""
        val collected = StringBuilder()
        val dataLines = mutableListOf<String>()
        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            if (collected.length < 1_000_000) {
                collected.append(line).append('\n')
            }
            if (line.isEmpty()) {
                val payload = dataLines.joinToString("\n")
                dataLines.clear()
                if (payload.isNotBlank() && McpProtocol.matchesResponseId(payload, expectedId)) break
            } else if (line.startsWith("data:")) {
                dataLines += line.removePrefix("data:").removePrefix(" ")
            }
        }
        return collected.toString()
    }

    private fun networkClient(server: McpServerRecord): OkHttpClient =
        httpClient.newBuilder()
            .callTimeout(server.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .connectTimeout(minOf(server.timeoutSeconds, 15).toLong(), TimeUnit.SECONDS)
            .readTimeout(server.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(server.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response)
                else response.close()
            }
        })
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
