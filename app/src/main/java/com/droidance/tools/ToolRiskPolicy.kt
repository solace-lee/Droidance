// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.core.agent.tools.*
import com.droidance.core.knowledge.tools.*
import com.droidance.core.device.tools.*

import com.droidance.tools.*

import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.UserInteractionState
import com.droidance.core.agent.config.ToolSafetyPolicy
import com.droidance.core.agent.config.ToolCapabilityRule
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.core.agent.safety.ToolApprovalScope
import com.droidance.core.agent.safety.ToolCapability
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

data class ToolConfirmationPrompt(
    val callId: String,
    val capability: ToolCapability,
    val approvalScope: ToolApprovalScope,
    val actionSummary: String,
    val reason: String,
    val irreversible: Boolean
)

/**
 * Generic action confirmation and lexical command-risk hints.
 * Shell patterns are heuristics, not an execution sandbox or a proof of isolation.
 * The program worker has a separate OS identity and exposes only mediated capabilities.
 */
internal object ToolRiskPolicy {
    const val CONFIRMATION_REQUIRED = "HIGH_RISK_CONFIRMATION_REQUIRED"

    data class Decision(
        val allowed: Boolean,
        val reason: String = "",
        val requiresConfirmation: Boolean = false,
        val rejection: com.droidance.core.agent.event.ToolExecutionResult? = null,
        val capability: ToolCapability? = null
    )

    data class ApprovalOverride(
        val blocked: Boolean = false,
        val approvalScope: ToolApprovalScope? = null,
        val grantKey: String? = null
    )

    private val confirmations = HighRiskConfirmationStore()

    fun remainingConfirmationMs(scope: TurnEventScope, callId: String): Long? =
        confirmations.remainingMs(scope, callId)

    fun pendingConfirmation(
        scope: TurnEventScope,
        callId: String?,
        toolName: String,
        arguments: String
    ): ToolConfirmationPrompt? = confirmations.pendingConfirmation(
        scope = scope,
        callId = callId,
        actionKey = actionKey(toolName, arguments)
    )?.let { pending ->
        ToolConfirmationPrompt(
            callId = pending.callId,
            capability = pending.capability,
            approvalScope = pending.approvalScope,
            actionSummary = pending.actionSummary,
            reason = pending.reason,
            irreversible = pending.irreversible
        )
    }

    fun respondToConfirmation(
        scope: TurnEventScope,
        callId: String,
        decision: ToolApprovalDecision?
    ): UserInteractionState? = confirmations.respond(scope, callId, decision)

    fun revoke(scope: TurnEventScope) = confirmations.revoke(scope)

    fun confirmationRejection(state: UserInteractionState) = ToolProtocolResult.notExecuted(
        code = when (state) {
            UserInteractionState.DENIED -> "HIGH_RISK_CONFIRMATION_DENIED"
            UserInteractionState.EXPIRED -> "HIGH_RISK_CONFIRMATION_EXPIRED"
            else -> error("Unexpected confirmation state: $state")
        },
        retryable = false
    )

    /**
     * Confirmation identity must be stable across processes and collision-resistant. Kotlin's
     * Int.hashCode is neither: two different destructive payloads can share a value, and the
     * value can change with runtime/platform details. Canonicalize JSON object keys first, then
     * bind the tool name and full payload to SHA-256.
     */
    private fun actionKey(toolName: String, arguments: String): String {
        val canonicalArguments = runCatching {
            canonicalize(Json.parseToJsonElement(arguments)).toString()
        }.getOrDefault(arguments)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$toolName\u0000$canonicalArguments".toByteArray(Charsets.UTF_8))
        return "$toolName:${digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }}"
    }

    private fun canonicalize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries
                .sortedBy { it.key }
                .associate { (key, value) -> key to canonicalize(value) }
        )
        is JsonArray -> JsonArray(element.map(::canonicalize))
        else -> element
    }

    private fun blockedOrConfirmed(
        scope: TurnEventScope,
        callId: String,
        toolName: String,
        arguments: String,
        capability: ToolCapability,
        approvalScope: ToolApprovalScope,
        actionSummary: String,
        reason: String,
        irreversible: Boolean = false,
        grantKey: String = capability.name
    ): Decision = when (val state = confirmations.consumeOrRequest(
        scope = scope,
        callId = callId,
        actionKey = actionKey(toolName, arguments),
        capability = capability,
        approvalScope = approvalScope,
        actionSummary = actionSummary,
        reason = reason,
        irreversible = irreversible,
        grantKey = grantKey
    )) {
        UserInteractionState.RESOLVED -> Decision(allowed = true)
        UserInteractionState.PENDING -> blocked(
            reason = reason,
            requiresConfirmation = true,
            capability = capability
        )
        else -> confirmationRejection(state).let {
            Decision(false, it.outputText, rejection = it, capability = capability)
        }
    }

    private fun blocked(
        reason: String,
        requiresConfirmation: Boolean = false,
        capability: ToolCapability? = null
    ): Decision {
        val rejection = ToolProtocolResult.notExecuted(
            code = if (requiresConfirmation) CONFIRMATION_REQUIRED else "TOOL_POLICY_BLOCKED",
            retryable = requiresConfirmation,
            details = buildJsonObject {
                put("reason", JsonPrimitive(reason))
                put("confirmation_required", JsonPrimitive(requiresConfirmation))
                capability?.let { put("capability", JsonPrimitive(it.name)) }
            }
        )
        return Decision(false, rejection.outputText, requiresConfirmation, rejection, capability)
    }

    fun assess(
        toolName: String,
        arguments: String,
        policy: ToolSafetyPolicy,
        scope: TurnEventScope,
        callId: String,
        approvalOverride: ApprovalOverride? = null
    ): Decision {
        if (approvalOverride?.blocked == true) {
            return blocked(
                reason = "This external tool is blocked by the user's per-tool policy.",
                requiresConfirmation = false,
                capability = ToolCapability.NETWORK
            )
        }
        if (toolName == DeviceToolNames.SHELL) {
            assessShellForbidden(arguments, policy)?.let { return it }
            assessShellDestructive(arguments, policy, scope, callId)?.let { return it }
        }

        val operation = operation(arguments)
        val summary = actionSummary(toolName, arguments, operation)
        val rule = matchingRule(toolName, operation, policy)
        if (rule != null) {
            val grantKey = approvalOverride?.grantKey ?: grantKeyForMcp(toolName, arguments)
                ?: rule.capability.name
            return blockedOrConfirmed(
                scope = scope,
                callId = callId,
                toolName = toolName,
                arguments = arguments,
                capability = rule.capability,
                approvalScope = approvalOverride?.approvalScope ?: rule.approvalScope,
                actionSummary = summary,
                reason = rule.reason,
                grantKey = grantKey
            )
        }

        val knownCapability = routineCapability(toolName)
        return if (knownCapability != null) {
            if (toolName in policy.confirmationTools) {
                return blockedOrConfirmed(
                    scope = scope,
                    callId = callId,
                    toolName = toolName,
                    arguments = arguments,
                    capability = fallbackCapability(toolName),
                    approvalScope = ToolApprovalScope.TASK,
                    actionSummary = summary,
                    reason = "$toolName can affect external communication, personal data, or device state."
                )
            }
            Decision(allowed = true, capability = knownCapability)
        } else {
            blocked(
                reason = UnclassifiedCapabilityReason,
                requiresConfirmation = false,
                capability = ToolCapability.DEVICE_CONTROL
            ).let {
                val rejection = ToolProtocolResult.notExecuted(
                    code = "TOOL_CAPABILITY_UNCLASSIFIED",
                    retryable = false,
                    details = buildJsonObject {
                        put("tool", JsonPrimitive(toolName))
                        put("reason", JsonPrimitive(UnclassifiedCapabilityReason))
                    }
                )
                Decision(false, rejection.outputText, false, rejection)
            }
        }
    }

    private fun matchingRule(
        toolName: String,
        operation: String?,
        policy: ToolSafetyPolicy
    ): ToolCapabilityRule? = policy.capabilityRules.firstOrNull { rule ->
        toolName in rule.tools && (rule.operations.isEmpty() || operation in rule.operations)
    }

    private fun assessShellForbidden(arguments: String, policy: ToolSafetyPolicy): Decision? {
        val command = runCatching {
            Json.parseToJsonElement(arguments).jsonObject["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }.getOrDefault("")
        if (command.isBlank()) return null

        val normalized = command.trim().replace(Regex("""\s+"""), " ")
        val lower = normalized.lowercase()

        // UI-tree reads and simulated input are forbidden: perception goes through screenshots, and
        // input through screen_act on the bound display with its coordinate mapping and checks.
        if (policy.shellForbiddenPatterns.any { Regex(it).containsMatchIn(lower) }) {
            return blocked(
                "UI-tree reads and simulated input are blocked by policy. Observe with screenshots and act through screen_act on the bound display.",
                capability = ToolCapability.SHELL
            )
        }
        return null
    }

    private fun assessShellDestructive(
        arguments: String,
        policy: ToolSafetyPolicy,
        scope: TurnEventScope,
        callId: String
    ): Decision? {
        val command = runCatching {
            Json.parseToJsonElement(arguments).jsonObject["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }.getOrDefault("")
        if (command.isBlank()) return null
        val lower = command.trim().replace(Regex("""\s+"""), " ").lowercase()
        if (policy.shellDestructivePatterns.any { Regex(it).containsMatchIn(lower) }) {
            return blockedOrConfirmed(
                scope = scope,
                callId = callId,
                toolName = DeviceToolNames.SHELL,
                arguments = arguments,
                capability = ToolCapability.SHELL,
                approvalScope = ToolApprovalScope.ONCE,
                actionSummary = actionSummary(DeviceToolNames.SHELL, arguments, operation(arguments)),
                reason = "This command may delete data, modify the system, or terminate processes. It requires a one-time confirmation.",
                irreversible = true
            )
        }
        return null
    }

    private fun routineCapability(toolName: String): ToolCapability? = when (toolName) {
        DeviceToolNames.ANDROID_READ -> ToolCapability.SCREEN_READ
        DeviceToolNames.ANDROID_ACT, DeviceToolNames.SCREEN_ACT -> ToolCapability.DEVICE_CONTROL
        "code", "workspace", "notes", "task_memo", "load_tools" -> ToolCapability.WORKSPACE
        "subagent" -> ToolCapability.KNOWLEDGE
        "mcp", "remote_task" -> ToolCapability.NETWORK
        "recall_skill", "save_skill", "read_skill_file", "skill_source", "verify_skill",
        "run_skill", "session_read", "session_search", "update_memory", "knowledge", "self_status", "experience",
        "effect_checkpoint" -> ToolCapability.KNOWLEDGE
        "wait", "ask_human", "report_result", "present_result_card", "done" -> ToolCapability.COMPLETION
        "program" -> ToolCapability.CODE_EXECUTION
        "automation", "proactive" -> ToolCapability.AUTOMATION
        "shell" -> ToolCapability.SHELL
        "read_notifications", "read_sms", "click_notification", "dismiss_notification" -> ToolCapability.PERSONAL_DATA
        "send_sms", "make_call" -> ToolCapability.EXTERNAL_COMMUNICATION
        "manage_app_takeover", "set_alarm" -> ToolCapability.SYSTEM_SETTINGS
        else -> null
    }

    private fun fallbackCapability(toolName: String): ToolCapability = when {
        toolName.contains("sms") || toolName.contains("call") -> ToolCapability.EXTERNAL_COMMUNICATION
        else -> ToolCapability.PERSONAL_DATA
    }

    private fun operation(arguments: String): String? = runCatching {
        val obj = Json.parseToJsonElement(arguments).jsonObject
        listOf("op", "operation", "action").firstNotNullOfOrNull { key ->
            obj[key]?.jsonPrimitive?.contentOrNull?.lowercase()?.takeIf(String::isNotBlank)
        }
    }.getOrNull()

    private fun actionSummary(toolName: String, arguments: String, operation: String?): String {
        if (toolName == "knowledge" && operation == "import_voice_contacts") {
            val path = runCatching {
                Json.parseToJsonElement(arguments).jsonObject["path"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.trim().orEmpty()
            if (path.isNotBlank()) {
                return "knowledge · import_voice_contacts · ${path.take(180)}"
            }
        }
        if (toolName == "mcp") {
            val server = runCatching {
                Json.parseToJsonElement(arguments).jsonObject["server_id"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            val tool = runCatching {
                Json.parseToJsonElement(arguments).jsonObject["tool_name"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            if (!server.isNullOrBlank() || !tool.isNullOrBlank()) {
                return listOfNotNull("mcp", server, tool).joinToString(" · ")
            }
        }
        if (toolName == DeviceToolNames.SHELL) {
            val command = runCatching {
                Json.parseToJsonElement(arguments).jsonObject["command"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.trim()
            if (!command.isNullOrBlank()) {
                return "shell · ${command.take(180)}"
            }
        }
        return if (operation.isNullOrBlank()) toolName else "$toolName · $operation"
    }

    private fun grantKeyForMcp(toolName: String, arguments: String): String? {
        if (toolName != "mcp") return null
        return runCatching {
            val obj = Json.parseToJsonElement(arguments).jsonObject
            val server = obj["server_id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            val tool = obj["tool_name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            if (server != null && tool != null) "NETWORK:mcp:$server:$tool" else null
        }.getOrNull()
    }

    private const val UnclassifiedCapabilityReason =
        "This tool has no declared capability policy and was blocked. Add an explicit capability rule before using it."
}
