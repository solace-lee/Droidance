// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.core.agent.tools.*
import com.droidance.core.knowledge.tools.*
import com.droidance.core.device.tools.*

import com.droidance.tools.*

import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import com.droidance.automation.ProactiveEventBus
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class MetaToolRegistrar(
    private val registerTool: (Tool) -> Unit,
    private val eventBus: ProactiveEventBus? = null
) {
    fun registerAll() {
        registerWait()
    }

    private fun registerWait() {
        registerTool(object : Tool {
            override val name = "wait"
            override val tier = ToolTier.CORE
            override val category = ToolCategory.SYSTEM
            override val definition = ToolDefinition(
                name,
                "Wait for a fixed time, or wait efficiently for the next device event (notification, wifi, " +
                    "bluetooth, battery, charging, app_foreground) without polling.",
                mapOf(
                    "ms" to ToolParameter("integer", "Fixed milliseconds to wait when event is omitted. Max 30000.", false),
                    "event" to ToolParameter(
                        "string",
                        "Optional event family to wait for. Returns immediately when a matching event arrives.",
                        false,
                        enumValues = listOf("notification", "wifi", "bluetooth", "battery", "charging", "app_foreground")
                    ),
                    "timeout_ms" to ToolParameter("integer", "Event wait timeout in milliseconds. Default 10000, max 30000.", false),
                    "package" to ToolParameter("string", "Optional package/app substring filter for event waits.", false),
                    "keyword" to ToolParameter("string", "Optional title/content substring filter for event waits.", false)
                )
            )

            override suspend fun execute(arguments: String): ToolExecutionResult {
                val root = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
                val event = root?.get("event")?.jsonPrimitive?.content?.trim()?.lowercase()
                if (!event.isNullOrBlank() && eventBus != null) {
                    val timeout = (root["timeout_ms"]?.jsonPrimitive?.longOrNull ?: 10_000L)
                        .coerceIn(100L, 30_000L)
                    val packageFilter = root["package"]?.jsonPrimitive?.content?.trim()?.lowercase().orEmpty()
                    val keywordFilter = root["keyword"]?.jsonPrimitive?.content?.trim()?.lowercase().orEmpty()
                    val matched = eventBus.await(timeout) { candidate ->
                        val type = candidate.type.name.lowercase()
                        val typeMatches = type.startsWith(event) ||
                            (event == "charging" && type.startsWith("charging_")) ||
                            (event == "battery" && type.startsWith("battery_")) ||
                            (event == "wifi" && type.startsWith("wifi_")) ||
                            (event == "bluetooth" && type.startsWith("bluetooth_"))
                        val packageMatches = packageFilter.isBlank() ||
                            candidate.packageName.lowercase().contains(packageFilter) ||
                            candidate.title.lowercase().contains(packageFilter)
                        val haystack = "${candidate.title}\n${candidate.content}".lowercase()
                        val keywordMatches = keywordFilter.isBlank() || haystack.contains(keywordFilter)
                        typeMatches && packageMatches && keywordMatches
                    }
                    val payload = buildJsonObject {
                        put("wait_kind", "event")
                        put("requested_event", event)
                        put("event_received", matched != null)
                        put("timed_out", matched == null)
                        matched?.let {
                            put("type", it.type.name)
                            put("source", it.source)
                            put("title", it.title)
                            put("content", it.content)
                            put("package_name", it.packageName)
                            put("network_name", it.networkName)
                            put("device_name", it.deviceName)
                            if (it.batteryPercent >= 0) put("battery_percent", it.batteryPercent)
                        }
                    }
                    return ToolProtocolResult.success(payload.toString()).copy(data = payload)
                }
                val ms = root?.get("ms")?.jsonPrimitive?.intOrNull ?: 1000
                val clamped = ms.coerceIn(100, 30000)
                delay(clamped.toLong())
                return ToolProtocolResult.success("Waited ${clamped}ms")
            }
        })
    }
}
