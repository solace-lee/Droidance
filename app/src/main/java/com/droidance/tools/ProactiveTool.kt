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
notification, charging_connected or charging_disconnected. For notification rules, package_filter matches
an Android package or visible app label; every whitespace-separated keyword must appear in the notification
title/body and exclude_keyword rejects matching notifications. auto_run defaults to false, which only posts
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
                enumValues = listOf("notification", "charging_connected", "charging_disconnected")
            ),
            "package_filter" to ToolParameter("string", "Optional Android package or app label filter.", false),
            "keyword" to ToolParameter("string", "Required notification words; whitespace-separated terms must all match.", false),
            "exclude_keyword" to ToolParameter("string", "Notification words that suppress the rule.", false),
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
                val now = System.currentTimeMillis()
                val rule = ProactiveRule(
                    title = title,
                    instruction = instruction,
                    triggerType = trigger,
                    packageFilter = input.string("package_filter").orEmpty(),
                    keyword = input.string("keyword").orEmpty(),
                    excludeKeyword = input.string("exclude_keyword").orEmpty(),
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
                val updated = current.copy(
                    title = input.string("title")?.trim() ?: current.title,
                    instruction = input.string("instruction")?.trim() ?: current.instruction,
                    triggerType = trigger,
                    packageFilter = input.string("package_filter") ?: current.packageFilter,
                    keyword = input.string("keyword") ?: current.keyword,
                    excludeKeyword = input.string("exclude_keyword") ?: current.excludeKeyword,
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
        else -> null
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}
