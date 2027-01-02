// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

@Serializable
enum class IdempotencyState {
    IN_PROGRESS,
    COMPLETED
}

@Serializable
data class IdempotencyEntry(
    val fingerprint: String,
    val toolName: String,
    val state: IdempotencyState,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
    val summary: String = ""
)

@Serializable
data class IdempotencyDocument(
    val schemaVersion: Int = CURRENT_IDEMPOTENCY_SCHEMA_VERSION,
    val entries: List<IdempotencyEntry> = emptyList()
) {
    init {
        require(schemaVersion == CURRENT_IDEMPOTENCY_SCHEMA_VERSION) {
            "Unsupported idempotency schema version: $schemaVersion"
        }
        require(entries.map(IdempotencyEntry::fingerprint).distinct().size == entries.size) {
            "Idempotency fingerprints must be unique"
        }
    }
}

sealed interface IdempotencyDecision {
    data class Allowed(val fingerprint: String) : IdempotencyDecision
    data class Blocked(val entry: IdempotencyEntry) : IdempotencyDecision
}

object OperationIdempotencyPolicy {
    private val externalWriteTools = setOf(
        "send_sms",
        "make_call",
        "set_alarm",
        "mcp",
        "remote_task",
        "manage_app_takeover",
        "notificationReply"
    )

    fun requiresLedger(toolName: String, arguments: String): Boolean {
        if (toolName in externalWriteTools) return true
        val root = runCatching {
            Json.parseToJsonElement(arguments) as? JsonObject
        }.getOrNull() ?: return false
        if (root.containsKey("effect_key") || root.containsKey("idempotency_key")) return true
        if (toolName == "screen_act") {
            val op = (root["op"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.lowercase()
            return op in setOf("type_text", "input_text") && root["submit"]?.toString() == "true"
        }
        if (toolName == "shell") {
            val command = (root["command"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty().lowercase()
            return listOf("curl -x post", "curl --request post", "curl -x delete", "sendmail", "aws s3 rm").any(command::contains)
        }
        return false
    }

    fun fingerprint(toolName: String, arguments: String, scope: String): String {
        val canonical = canonicalizeArguments(arguments)
        val material = "${toolName.trim()}\u0000${scope.trim()}\u0000$canonical"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$toolName:$digest"
    }

    fun explicitScope(arguments: String): String? {
        val root = runCatching {
            Json.parseToJsonElement(arguments) as? JsonObject
        }.getOrNull() ?: return null
        return sequenceOf("effect_key", "idempotency_key")
            .mapNotNull { key -> (root[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
            .firstOrNull(String::isNotBlank)
    }

    private fun canonicalizeArguments(arguments: String): String = runCatching {
        canonicalize(Json.parseToJsonElement(arguments)).toString()
    }.getOrElse {
        arguments.trim().replace(Regex("\\s+"), " ")
    }

    private fun canonicalize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries.sortedBy { it.key }.associate { (key, value) ->
                key to canonicalize(value)
            }
        )
        is JsonArray -> JsonArray(element.map(::canonicalize))
        else -> element
    }
}

object IdempotencyReducer {
    fun begin(
        document: IdempotencyDocument,
        toolName: String,
        arguments: String,
        scope: String,
        nowMs: Long,
        ttlMs: Long = DEFAULT_IDEMPOTENCY_TTL_MS
    ): Pair<IdempotencyDocument, IdempotencyDecision> {
        val fingerprint = OperationIdempotencyPolicy.fingerprint(toolName, arguments, scope)
        val active = document.entries.filter { it.expiresAtMs > nowMs }
        val existing = active.firstOrNull { it.fingerprint == fingerprint }
        if (existing != null) {
            return document.copy(entries = active) to IdempotencyDecision.Blocked(existing)
        }
        val entry = IdempotencyEntry(
            fingerprint = fingerprint,
            toolName = toolName,
            state = IdempotencyState.IN_PROGRESS,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            expiresAtMs = nowMs + ttlMs.coerceAtLeast(1_000L)
        )
        val entries = (active + entry)
            .sortedByDescending(IdempotencyEntry::updatedAtMs)
            .take(MAX_ENTRIES)
        return document.copy(entries = entries) to IdempotencyDecision.Allowed(fingerprint)
    }

    fun complete(
        document: IdempotencyDocument,
        fingerprint: String,
        summary: String,
        nowMs: Long
    ): IdempotencyDocument = document.copy(entries = document.entries.map { entry ->
        if (entry.fingerprint != fingerprint) entry else entry.copy(
            state = IdempotencyState.COMPLETED,
            updatedAtMs = nowMs,
            summary = summary.trim().take(240)
        )
    })

    fun release(
        document: IdempotencyDocument,
        fingerprint: String
    ): IdempotencyDocument = document.copy(entries = document.entries.filterNot { it.fingerprint == fingerprint })
}

const val CURRENT_IDEMPOTENCY_SCHEMA_VERSION = 1
const val DEFAULT_IDEMPOTENCY_TTL_MS = 15 * 60 * 1000L
private const val MAX_ENTRIES = 256
