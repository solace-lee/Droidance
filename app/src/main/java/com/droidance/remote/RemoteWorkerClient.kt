// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.remote

import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

class RemoteWorkerException(
    val code: String,
    message: String
) : Exception(message)

/**
 * Minimal HTTP client for the documented remote-worker protocol:
 * POST /v1/tasks, GET /v1/tasks/{id}, POST /v1/tasks/{id}/approval, POST /v1/tasks/{id}/cancel.
 */
@Singleton
class RemoteWorkerClient @Inject constructor(
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    suspend fun submit(worker: RemoteWorkerConfig, instruction: String, context: String): RemoteTaskSnapshot =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("instruction", instruction)
                if (context.isNotBlank()) put("context", context)
            }
            request(worker, "POST", "/v1/tasks", payload.toString())
                .let { parseTask(worker, it, fallbackJobId = null) }
        }

    suspend fun status(worker: RemoteWorkerConfig, jobId: String): RemoteTaskSnapshot =
        withContext(Dispatchers.IO) {
            request(worker, "GET", "/v1/tasks/${encodeSegment(jobId)}", null)
                .let { parseTask(worker, it, fallbackJobId = jobId) }
        }

    suspend fun decide(
        worker: RemoteWorkerConfig,
        jobId: String,
        decision: String,
        note: String
    ): RemoteTaskSnapshot = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("decision", decision)
            if (note.isNotBlank()) put("note", note)
        }
        request(worker, "POST", "/v1/tasks/${encodeSegment(jobId)}/approval", payload.toString())
            .let { parseTask(worker, it, fallbackJobId = jobId) }
    }

    suspend fun cancel(worker: RemoteWorkerConfig, jobId: String): RemoteTaskSnapshot =
        withContext(Dispatchers.IO) {
            request(worker, "POST", "/v1/tasks/${encodeSegment(jobId)}/cancel", "{}")
                .let { parseTask(worker, it, fallbackJobId = jobId) }
        }

    private fun request(
        worker: RemoteWorkerConfig,
        method: String,
        path: String,
        body: String?
    ): String {
        val endpoint = worker.endpoint.trim().trimEnd('/')
        val url = (endpoint + path).toHttpUrlOrNull()
            ?: throw RemoteWorkerException("REMOTE_INVALID_ENDPOINT", "Remote worker endpoint is not a valid HTTP(S) URL")
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Droidance/${com.droidance.BuildConfig.VERSION_NAME}")
        if (worker.token.isNotBlank()) builder.header("Authorization", "Bearer ${worker.token}")
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
            else -> throw RemoteWorkerException("REMOTE_INVALID_REQUEST", "Unsupported remote worker method")
        }
        val network = httpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(50, TimeUnit.SECONDS)
            .build()
        val call = network.newCall(builder.build())
        val response = try {
            call.execute()
        } catch (error: IOException) {
            throw RemoteWorkerException(
                "REMOTE_CONNECTION_FAILED",
                "Remote worker connection failed: ${sanitize(worker, error.message ?: error.javaClass.simpleName).take(220)}"
            )
        }
        response.use { raw ->
            val text = try {
                readLimitedBody(worker, raw)
            } catch (error: IOException) {
                throw RemoteWorkerException(
                    "REMOTE_CONNECTION_FAILED",
                    "Remote worker response failed: ${sanitize(worker, error.message ?: error.javaClass.simpleName).take(220)}"
                )
            }
            if (raw.code !in 200..299) {
                val detail = extractError(text)
                val code = when (raw.code) {
                    401, 403 -> "REMOTE_AUTH_FAILED"
                    404 -> "REMOTE_NOT_FOUND"
                    409 -> "REMOTE_STATE_CONFLICT"
                    429 -> "REMOTE_RATE_LIMITED"
                    in 500..599 -> "REMOTE_SERVER_ERROR"
                    else -> "REMOTE_HTTP_ERROR"
                }
                throw RemoteWorkerException(
                    code,
                    "Remote worker HTTP ${raw.code}" + detail.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()
                )
            }
            return text
        }
    }

    private fun readLimitedBody(worker: RemoteWorkerConfig, response: Response): String {
        val body = response.body ?: return ""
        val source = body.source()
        val buffer = Buffer()
        val limit = 512L * 1024L
        while (buffer.size < limit) {
            val read = source.read(buffer, minOf(16_384L, limit - buffer.size))
            if (read == -1L) break
        }
        return sanitize(worker, buffer.readUtf8())
    }

    private fun parseTask(
        worker: RemoteWorkerConfig,
        rawBody: String,
        fallbackJobId: String?
    ): RemoteTaskSnapshot {
        val obj = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrElse {
            throw RemoteWorkerException("REMOTE_INVALID_RESPONSE", "Remote worker returned invalid JSON")
        }
        val jobId = obj.string("job_id") ?: obj.string("id") ?: fallbackJobId
            ?: throw RemoteWorkerException("REMOTE_INVALID_RESPONSE", "Remote worker response is missing job_id")
        val status = RemoteTaskProtocol.normalizedStatus(obj.string("status"))
        val artifacts = obj["artifacts"]?.let { element ->
            when (element) {
                is JsonArray -> element.mapNotNull { item ->
                    when (item) {
                        is JsonPrimitive -> item.contentOrNull
                        else -> item.toString()
                    }
                }
                is JsonPrimitive -> listOfNotNull(element.contentOrNull)
                else -> emptyList()
            }
        }.orEmpty().take(12).map { sanitize(worker, it).take(4_000) }
        val approval = obj.string("approval_prompt") ?: obj.string("approvalPrompt")
        val error = obj.string("error")
            ?: obj.string("message")?.takeIf { status in setOf("failed", "error", "cancelled") }
        return RemoteTaskSnapshot(
            jobId = jobId.take(200),
            status = status,
            result = obj.valueText("result")?.let { sanitize(worker, it) }?.take(20_000).orEmpty(),
            artifacts = artifacts,
            approvalPrompt = approval?.let { sanitize(worker, it) }?.take(4_000),
            error = error?.let { sanitize(worker, it) }?.take(2_000)
        )
    }

    private fun extractError(raw: String): String {
        val parsed = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        return parsed?.let { obj ->
            obj.string("error") ?: obj.string("message") ?: obj.valueText("error")
        }.orEmpty().replace(Regex("""(?i)bearer\s+\S+"""), "Bearer [redacted]").take(240)
    }

    private fun sanitize(worker: RemoteWorkerConfig, text: String): String {
        var result = text
        val token = worker.token
        if (token.length >= 4) result = result.replace(token, "[redacted]")
        return result.replace(Regex("""(?i)bearer\s+\S+"""), "Bearer [redacted]")
    }

    private fun encodeSegment(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > 200) {
            throw RemoteWorkerException("REMOTE_INVALID_JOB_ID", "Invalid remote job id")
        }
        return URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.valueText(key: String): String? {
        val element = this[key] ?: return null
        return when (element) {
            is JsonPrimitive -> element.contentOrNull
            else -> element.toString()
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
