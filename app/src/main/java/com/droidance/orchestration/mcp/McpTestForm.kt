// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

data class McpTestField(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean,
    val enumValues: List<String> = emptyList(),
    val defaultValue: String? = null
)

data class McpTestSchema(
    val fields: List<McpTestField>,
    val rawJson: String
) {
    val hasStructuredFields: Boolean get() = fields.isNotEmpty()
}

fun parseMcpTestSchema(schemaJson: String): McpTestSchema {
    val root = runCatching { Json.parseToJsonElement(schemaJson).jsonObject }
        .getOrElse { JsonObject(emptyMap()) }
    val properties = root["properties"] as? JsonObject ?: JsonObject(emptyMap())
    val required = (root["required"] as? JsonArray)
        .orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .toSet()
    val fields = properties.map { (name, element) ->
        val property = element as? JsonObject ?: JsonObject(emptyMap())
        val enumValues = (property["enum"] as? JsonArray)
            .orEmpty()
            .mapNotNull { primitive -> (primitive as? JsonPrimitive)?.contentOrNull }
        val type = (property["type"] as? JsonPrimitive)?.contentOrNull?.takeIf {
            it in TYPES
        } ?: when {
            property["properties"] is JsonObject -> "object"
            property["items"] != null -> "array"
            else -> "string"
        }
        val default = property["default"]?.let { value ->
            when (value) {
                is JsonPrimitive -> value.contentOrNull
                else -> Json.encodeToString(JsonElement.serializer(), value)
            }
        }
        McpTestField(
            name = name,
            type = type,
            description = (property["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            required = name in required,
            enumValues = enumValues,
            defaultValue = default
        )
    }.sortedBy { it.name }
    return McpTestSchema(fields, schemaJson)
}

fun buildMcpTestArguments(
    schema: McpTestSchema,
    textValues: Map<String, String>,
    booleanValues: Map<String, Boolean>
): Result<JsonObject> = runCatching {
    val output = linkedMapOf<String, JsonElement>()
    schema.fields.forEach { field ->
        if (field.type == "boolean") {
            val value = booleanValues[field.name] ?: field.defaultValue?.toBooleanStrictOrNull() ?: false
            if (value || field.required) output[field.name] = JsonPrimitive(value)
            return@forEach
        }
        val raw = textValues[field.name]?.trim().orEmpty()
        if (raw.isEmpty()) {
            if (field.required) throw IllegalArgumentException("${field.name} is required")
            return@forEach
        }
        when (field.type) {
            "integer" -> {
                val value = raw.toLongOrNull()
                    ?: throw IllegalArgumentException("${field.name} must be an integer")
                output[field.name] = JsonPrimitive(value)
            }
            "number" -> {
                val value = raw.toDoubleOrNull()
                    ?: throw IllegalArgumentException("${field.name} must be a number")
                require(value.isFinite()) { "${field.name} must be finite" }
                output[field.name] = JsonPrimitive(value)
            }
            "object" -> {
                val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull()
                    ?: throw IllegalArgumentException("${field.name} must be a JSON object")
                if (parsed !is JsonObject) throw IllegalArgumentException("${field.name} must be a JSON object")
                output[field.name] = parsed
            }
            "array" -> {
                val parsed = runCatching { Json.parseToJsonElement(raw) }.getOrNull()
                    ?: throw IllegalArgumentException("${field.name} must be a JSON array")
                if (parsed !is JsonArray) throw IllegalArgumentException("${field.name} must be a JSON array")
                output[field.name] = parsed
            }
            else -> {
                if (field.enumValues.isNotEmpty() && raw !in field.enumValues) {
                    throw IllegalArgumentException("${field.name} is not an allowed value")
                }
                output[field.name] = JsonPrimitive(raw)
            }
        }
    }
    val result = JsonObject(output)
    val encoded = Json.encodeToString(JsonElement.serializer(), result)
    require(encoded.length <= 65_536) { "MCP tool arguments are too large" }
    result
}

private val TYPES = setOf("string", "integer", "number", "boolean", "object", "array")
