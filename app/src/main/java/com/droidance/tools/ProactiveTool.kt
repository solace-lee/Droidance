// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.automation.ProactiveRule
import com.droidance.automation.ProactiveRuleManager
import com.droidance.automation.ProactiveTriggerType
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** User-authorized wake conditions for the proactive assistant. */
@Singleton
class ProactiveTool @Inject constructor(
    private val manager: ProactiveRuleManager
) : Tool {
    override val name = "proactive"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.META

    override val definition = ToolDefinition(
        name = name,
        description = """
Manage opt-in proactive triggers. Use list to inspect rules, create to add a rule, update to change one,
delete to remove it, set_enabled to pause/resume it, and run_now to enqueue a manual trial. trigger_type is
notification, charging_connected, charging_disconnected, wifi_connected, wifi_disconnected,
bluetooth_connected, bluetooth_disconnected, time_daily, battery_low, battery_charged or app_foreground.
For notification rules, package_filter matches an Android package or visible app label; every whitespace-separated
keyword must appear in the notification title/body and exclude_keyword rejects matching notifications.
wifi filters use network_name, Bluetooth filters use device_name, time_daily uses time_of_day (HH:mm),
battery_low uses battery_threshold, and app_foreground uses package_filter. auto_run defaults to false, which only posts
a suggestion notification the user must tap. Set auto_run=true only when the user explicitly requests
automatic execution. Never configure an automatic rule that sends messages, pays, deletes data or performs
another irreversible action without an explicit confirmation boundary.
        """.trimIndent(),
        parameters = linkedMapOf(
            "op" to ToolParameter(
                "string",
                "Operation to perform.",
                true,
                enumValues = listOf("list", "create", "update", "delete", "set_enabled", "run_now")
            ),
            "id" to ToolParameter("string", "Rule id for update/delete/set_enabled/run_now.", false),
            "title" to ToolParameter("string", "Short human-readable rule title.", false),
            "instruction" to ToolParameter(
                "string",
                "What Droidance should prepare or do when the trigger fires. A summary or draft is the safe default.",
                false
            ),
            "trigger_type" to ToolParameter(
                "string",
                "Event that activates the rule.",
                false,
                enumValues = listOf(
                    "notification", "charging_connected", "charging_disconnected",
                    "wifi_connected", "wifi_disconnected", "bluetooth_connected", "bluetooth_disconnected",
                    "time_daily", "battery_low", "battery_charged", "app_foreground"
                )
            ),
            "package_filter" to ToolParameter("string", "Optional Android package or app label filter.", false),
            "keyword" to ToolParameter("string", "Required notification words; whitespace-separated terms must all match.", false),
            "exclude_keyword" to ToolParameter("string", "Notification words that suppress the rule.", false),
            "network_name" to ToolParameter("string", "Optional WiFi SSID substring filter.", false),
            "device_name" to ToolParameter("string", "Optional Bluetooth device name substring filter.", false),
            "time_of_day" to ToolParameter("string", "Daily trigger time in HH:mm local time.", false),
            "battery_threshold" to ToolParameter("integer", "Battery percentage threshold for battery_low (1-100).", false),
            "auto_run" to ToolParameter("boolean", "Run automatically instead of posting a suggestion. Default false.", false),
            "enabled" to ToolParameter("boolean", "Whether the rule is active.", false)
        )
    )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }
            .getOrElse { return ToolProtocolResult.invalidArguments() }
        val op = input.string("op")?.lowercase()
            ?: return ToolProtocolResult.missingArgument("op")
        return when (op) {
            "list" -> {
                val payload = buildJsonObject {
                    put("rules", JsonArray(manager.rules.value.map { Json.encodeToJsonElement(ProactiveRule.serializer(), it) }))
                }
                ToolProtocolResult.success(payload.toString()).copy(data = payload)
            }
            "create" -> {
                val title = input.string("title")?.trim()?.takeIf(String::isNotBlank)
                    ?: return ToolProtocolResult.missingArgument("title")
                val instruction = input.string("instruction")?.trim()?.takeIf(String::isNotBlank)
                    ?: return ToolProtocolResult.missingArgument("instruction")
                val triggerRaw = input.string("trigger_type")
                    ?: return ToolProtocolResult.missingArgument("trigger_type")
                val trigger = parseTrigger(triggerRaw)
                    ?: return ToolProtocolResult.invalidArgument(
                        "trigger_type", "expected_supported_trigger", triggerRaw
                    )
                val networkName = input.string("network_name").orEmpty()
                val deviceName = input.string("device_name").orEmpty()
                val timeOfDay = input.string("time_of_day").orEmpty()
                val batteryThreshold = input.integer("battery_threshold") ?: 20
                if (trigger == ProactiveTriggerType.TIME_DAILY &&
                    runCatching { java.time.LocalTime.parse(timeOfDay) }.isFailure
                ) return ToolProtocolResult.invalidArgument("time_of_day", "expected_HH_mm", timeOfDay)
                if (batteryThreshold !in 1..100) {
                    return ToolProtocolResult.invalidArgument("battery_threshold", "outside_range")
                }
                val now = System.currentTimeMillis()
                val rule = ProactiveRule(
                    title = title,
                    instruction = instruction,
                    triggerType = trigger,
                    packageFilter = input.string("package_filter").orEmpty(),
                    keyword = input.string("keyword").orEmpty(),
                    excludeKeyword = input.string("exclude_keyword").orEmpty(),
                    networkNameFilter = networkName,
                    deviceNameFilter = deviceName,
                    timeOfDay = timeOfDay,
                    batteryThreshold = batteryThreshold,
                    autoRun = input.boolean("auto_run") ?: false,
                    enabled = input.boolean("enabled") ?: true,
                    createdAtMs = now,
                    updatedAtMs = now
                )
                saved(manager.upsert(rule))
            }
            "update" -> {
                val id = input.string("id") ?: return ToolProtocolResult.missingArgument("id")
                val current = manager.rules.value.firstOrNull { it.id == id }
                    ?: return ToolProtocolResult.notExecuted("PROACTIVE_RULE_NOT_FOUND", false)
                val triggerRaw = input.string("trigger_type")
                val trigger = if (triggerRaw == null) current.triggerType else {
                    parseTrigger(triggerRaw) ?: return ToolProtocolResult.invalidArgument(
                        "trigger_type", "expected_supported_trigger", triggerRaw
                    )
                }
                val timeOfDay = input.string("time_of_day") ?: current.timeOfDay
                val batteryThreshold = input.integer("battery_threshold") ?: current.batteryThreshold
                if (trigger == ProactiveTriggerType.TIME_DAILY &&
                    runCatching { java.time.LocalTime.parse(timeOfDay) }.isFailure
                ) return ToolProtocolResult.invalidArgument("time_of_day", "expected_HH_mm", timeOfDay)
                if (batteryThreshold !in 1..100) {
                    return ToolProtocolResult.invalidArgument("battery_threshold", "outside_range")
                }
                val updated = current.copy(
                    title = input.string("title")?.trim() ?: current.title,
                    instruction = input.string("instruction")?.trim() ?: current.instruction,
                    triggerType = trigger,
                    packageFilter = input.string("package_filter") ?: current.packageFilter,
                    keyword = input.string("keyword") ?: current.keyword,
                    excludeKeyword = input.string("exclude_keyword") ?: current.excludeKeyword,
                    networkNameFilter = input.string("network_name") ?: current.networkNameFilter,
                    deviceNameFilter = input.string("device_name") ?: current.deviceNameFilter,
                    timeOfDay = timeOfDay,
                    batteryThreshold = batteryThreshold,
                    autoRun = input.boolean("auto_run") ?: current.autoRun,
                    enabled = input.boolean("enabled") ?: current.enabled,
                    updatedAtMs = System.currentTimeMillis()
                )
                saved(manager.upsert(updated))
            }
            "delete" -> {
                val id = input.string("id") ?: return ToolProtocolResult.missingArgument("id")
                val deleted = manager.delete(id)
                ToolProtocolResult.success(buildJsonObject { put("deleted", JsonPrimitive(deleted)); put("id", JsonPrimitive(id)) }.toString())
            }
            "set_enabled" -> {
                val id = input.string("id") ?: return ToolProtocolResult.missingArgument("id")
                val enabled = input.boolean("enabled") ?: return ToolProtocolResult.missingArgument("enabled")
                val saved = manager.setEnabled(id, enabled)
                ToolProtocolResult.success(buildJsonObject { put("updated", JsonPrimitive(saved)); put("enabled", JsonPrimitive(enabled)) }.toString())
            }
            "run_now" -> {
                val id = input.string("id") ?: return ToolProtocolResult.missingArgument("id")
                val queued = manager.runNow(id)
                ToolProtocolResult.success(buildJsonObject { put("queued", JsonPrimitive(queued)); put("id", JsonPrimitive(id)) }.toString())
            }
            else -> ToolProtocolResult.invalidArgument("op", "unsupported_value", op)
        }
    }

    private fun saved(rule: ProactiveRule): ToolExecutionResult {
        val payload = buildJsonObject {
            put("rule", Json.encodeToJsonElement(ProactiveRule.serializer(), rule))
        }
        return ToolProtocolResult.success(payload.toString()).copy(data = payload)
    }

    private fun parseTrigger(raw: String?): ProactiveTriggerType? = when (raw?.trim()?.lowercase()) {
        "notification" -> ProactiveTriggerType.NOTIFICATION
        "charging_connected" -> ProactiveTriggerType.CHARGING_CONNECTED
        "charging_disconnected" -> ProactiveTriggerType.CHARGING_DISCONNECTED
        "wifi_connected" -> ProactiveTriggerType.WIFI_CONNECTED
        "wifi_disconnected" -> ProactiveTriggerType.WIFI_DISCONNECTED
        "bluetooth_connected" -> ProactiveTriggerType.BLUETOOTH_CONNECTED
        "bluetooth_disconnected" -> ProactiveTriggerType.BLUETOOTH_DISCONNECTED
        "time_daily" -> ProactiveTriggerType.TIME_DAILY
        "battery_low" -> ProactiveTriggerType.BATTERY_LOW
        "battery_charged" -> ProactiveTriggerType.BATTERY_CHARGED
        "app_foreground" -> ProactiveTriggerType.APP_FOREGROUND
        else -> null
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

    private fun JsonObject.integer(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.contentOrNull?.toIntOrNull()
}
