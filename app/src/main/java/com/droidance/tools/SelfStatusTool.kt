// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import android.content.Context
import android.os.Build
import com.droidance.BuildConfig
import com.droidance.core.agent.device.ExecutionContextStore
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.agent.tools.VisibleToolSurface
import com.droidance.core.device.agent.device.RuntimeProcessRole
import com.droidance.core.knowledge.memory.DurableMemoryStore
import com.droidance.core.knowledge.memory.ProgressiveMemoryScope
import com.droidance.core.knowledge.skill.SkillEngine
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Read-only introspection of identity, current tool surface and local store counts. */
class SelfStatusTool(
    private val context: Context,
    private val knowledgeRepository: LocalDeviceKnowledgeRepository,
    private val memoryStore: DurableMemoryStore,
    private val skillEngine: SkillEngine,
    private val experienceCount: suspend () -> Int,
    private val executionContextStore: ExecutionContextStore,
    private val registeredTools: () -> Set<String>,
    private val providerSummary: () -> JsonObject,
    private val description: String
) : Tool {
    override val name = "self_status"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.META

    override val definition: ToolDefinition
        get() = ToolDefinition(
            name = name,
            description = description,
            parameters = linkedMapOf(
                "section" to ToolParameter(
                    "string",
                    "Optional section to return. Omit for the complete status.",
                    false,
                    enumValues = listOf("all", "identity", "runtime", "capabilities", "stores")
                )
            )
        )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val input = if (arguments.isBlank()) JsonObject(emptyMap())
        else runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return ToolProtocolResult.invalidArguments()
        val section = (input["section"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "all"
        if (section !in SECTIONS) {
            return ToolProtocolResult.invalidArgument("section", "unsupported_value", section)
        }
        val surface = coroutineContext[VisibleToolSurface]?.names
        val visibleTools = (surface ?: registeredTools()).sorted()
        val payload = withContext(Dispatchers.IO) {
            buildStatus(section, visibleTools, surfaceKnown = surface != null)
        }
        return ToolProtocolResult.success(payload.toString()).copy(data = payload)
    }

    private suspend fun buildStatus(
        section: String,
        visibleTools: List<String>,
        surfaceKnown: Boolean
    ): JsonObject = buildJsonObject {
        if (section == "all" || section == "identity") {
            put("identity", buildJsonObject {
                put("name", "Droidance")
                put("package", context.packageName)
                put("version_name", BuildConfig.VERSION_NAME)
                put("version_code", BuildConfig.VERSION_CODE)
                put("build_type", if (BuildConfig.DEBUG) "debug" else "release")
                put("android_api", Build.VERSION.SDK_INT)
            })
        }
        if (section == "all" || section == "runtime") {
            val execution = executionContextStore.current()
            put("runtime", buildJsonObject {
                put("process_role", if (RuntimeProcessRole.isOwner) "runtime_owner" else "app")
                put("execution_bound", execution != null)
                put("mode", execution?.mode?.name?.let(::JsonPrimitive) ?: JsonNull)
                put("execution_space", execution?.space?.name?.let(::JsonPrimitive) ?: JsonNull)
                put("display_id", execution?.displayId?.let(::JsonPrimitive) ?: JsonNull)
                put("execution_id", execution?.executionId?.let(::JsonPrimitive) ?: JsonNull)
                put("provider", providerSummary())
            })
        }
        if (section == "all" || section == "capabilities") {
            val groups = linkedMapOf(
                "device_control" to setOf("android_read", "android_act", "screen_act", "shell"),
                "knowledge" to setOf("knowledge", "update_memory", "experience"),
                "self_management" to setOf("self_status"),
                "skills" to setOf("recall_skill", "read_skill_file", "save_skill", "verify_skill", "run_skill"),
                "workspace" to setOf("workspace", "notes", "task_memo"),
                "orchestration" to setOf("subagent", "mcp", "program", "code"),
                "automation" to setOf("automation", "manage_app_takeover"),
                "completion" to setOf("done", "report_result", "present_result_card", "ask_human")
            )
            val visibleSet = visibleTools.toSet()
            put("capabilities", buildJsonObject {
                put("tool_surface_known", surfaceKnown)
                put("visible_tool_count", visibleTools.size)
                put("visible_tools", JsonArray(visibleTools.map(::JsonPrimitive)))
                put("available_groups", JsonArray(
                    groups.filterValues { names -> names.any { it in visibleSet } }.keys.map(::JsonPrimitive)
                ))
                put("unavailable_groups", JsonArray(
                    groups.filterValues { names -> names.none { it in visibleSet } }.keys.map(::JsonPrimitive)
                ))
                put("registered_tool_count", registeredTools().size)
            })
        }
        if (section == "all" || section == "stores") {
            val knowledge = knowledgeRepository.state.value.records
            val memory = memoryStore.contextSnapshot()
            val skills = skillEngine.loadAllSkills()
            put("stores", buildJsonObject {
                put("knowledge", buildJsonObject {
                    put("total", knowledge.size)
                    put("active", knowledge.count { it.status.name != "ARCHIVED" })
                    put("contacts", knowledge.count { it.kind.name == "CONTACT" })
                    put("by_kind", JsonObject(knowledge.groupingBy { it.kind.name.lowercase() }
                        .eachCount().toSortedMap().mapValues { JsonPrimitive(it.value) }))
                    put("by_status", JsonObject(knowledge.groupingBy { it.status.name.lowercase() }
                        .eachCount().toSortedMap().mapValues { JsonPrimitive(it.value) }))
                })
                put("memory", buildJsonObject {
                    put("total", memory.entries.size)
                    put("profile", memory.entries.count { it.scope == ProgressiveMemoryScope.PROFILE })
                    put("long_term", memory.entries.count { it.scope == ProgressiveMemoryScope.LONG_TERM })
                    put("diagnostics", memory.diagnostics.size)
                })
                put("skills", buildJsonObject {
                    put("total", skills.size)
                    put("active", skills.count { !it.isDraft })
                    put("drafts", skills.count { it.isDraft })
                    put("enabled", skills.count { it.enabled && !it.isDraft })
                })
                put("experience", buildJsonObject {
                    put("active", experienceCount())
                })
            })
        }
        if (section == "all") {
            put("self_management", buildJsonObject {
                put("write_receipt_required", true)
                put("contains_secrets", false)
                put("knowledge_tool", "knowledge")
                put("memory_tool", "update_memory")
            })
        }
    }

    private companion object {
        val SECTIONS = setOf("all", "identity", "runtime", "capabilities", "stores")
    }
}
