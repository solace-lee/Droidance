// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import android.content.Context
import com.droidance.core.agent.tools.*
import com.droidance.core.knowledge.tools.*
import com.droidance.core.device.tools.*

import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import com.droidance.core.agent.device.ExecutionContextStore
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import com.droidance.settings.ProviderConfigManager
import com.droidance.voicecontacts.LocalVoiceContactRepository
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Owns knowledge, memory and skill tools; execution facts still pass through ToolExecutor. */
@Singleton
class KnowledgeToolHandler @Inject constructor(
    @ApplicationContext private val appContext: Context,
    val skillEngine: com.droidance.core.knowledge.skill.SkillEngine,
    private val sessionIndex: com.droidance.memory.SessionIndex,
    private val experiences: com.droidance.memory.ExperienceRepository,
    private val durableMemoryStore: com.droidance.core.knowledge.memory.DurableMemoryStore,
    private val toolTurnServices: ToolTurnServices,
    private val ruleConfigManager: com.droidance.config.RuleConfigManager,
    private val programEvents: com.droidance.core.agent.event.AgentEventStore,
    private val programBlobs: com.droidance.core.agent.blob.BlobStore,
    private val operationRecorder: com.droidance.agent.OperationRecorder,
    private val executionContextStore: ExecutionContextStore,
    private val deviceKnowledgeRepository: LocalDeviceKnowledgeRepository,
    private val voiceContactRepository: LocalVoiceContactRepository,
    private val personalMemoryStore: com.droidance.memory.PersonalMemoryStore,
    private val appAdapterRepository: com.droidance.knowledge.AppAdapterRepository,
    private val providerConfigManager: ProviderConfigManager
) {
    fun installedVersions(packages: Set<String>) = experiences.installedVersions(packages)

    fun registerAll(
        register: (Tool) -> Unit,
        programTool: com.droidance.program.ProgramTool,
        queryContent: suspend (String) -> ToolExecutionResult,
        registeredTools: () -> Set<String>
    ) {
        register(SelfStatusTool(
            context = appContext,
            knowledgeRepository = deviceKnowledgeRepository,
            memoryStore = durableMemoryStore,
            skillEngine = skillEngine,
            experienceCount = experiences::activeCount,
            executionContextStore = executionContextStore,
            registeredTools = registeredTools,
            providerSummary = {
                val config = providerConfigManager.getDefaultConfig()
                if (config == null) buildJsonObject {
                    put("configured", false)
                } else buildJsonObject {
                    put("configured", true)
                    put("provider_name", config.name)
                    put("model", providerConfigManager.getCurrentModel(config))
                    put(
                        "transport",
                        config.resolvedTransportOrNull()?.name?.let(::JsonPrimitive) ?: JsonNull
                    )
                }
            },
            description = ruleConfigManager.readMarkdownSection("self_model.md", "self_status_tool_description")
        ))
        register(KnowledgeTool(
            repository = deviceKnowledgeRepository,
            voiceContacts = voiceContactRepository,
            personalMemory = personalMemoryStore,
            appAdapters = appAdapterRepository,
            description = ruleConfigManager.readMarkdownSection("self_model.md", "knowledge_tool_description") +
                "\nPersonal memory: memory_upsert, memory_list, memory_search, memory_delete, memory_forget. " +
                "Never store credentials. Built-in app playbooks: app_adapter with query and/or package_name.",
            queryContent = queryContent,
            scope = {
                toolTurnServices.requireCurrent().sessionContext.let {
                    com.droidance.core.agent.event.TurnEventScope(it.threadId, it.turnId)
                }
            },
            callId = {
                kotlin.coroutines.coroutineContext[ToolInvocation]?.callId
            }
        ))
        register(EffectCheckpointTool(programEvents, scope = {
            toolTurnServices.requireCurrent().sessionContext.let {
                com.droidance.core.agent.event.TurnEventScope(it.threadId, it.turnId)
            }
        }, description = ruleConfigManager.readMarkdownSection("completion_recovery.md", "effect_checkpoint")))
        KnowledgeToolRegistrar(
            readSession = { args -> toolTurnServices.requireCurrent().history.read(args) },
            registerTool = register,
            searchMemories = sessionIndex::formatSearch,
            expandEpisode = sessionIndex::formatCandidate,
            expandExperience = experiences::expand,
            expandMemory = durableMemoryStore::expand,
            recallSkill = skillEngine::recallSkill,
            searchSkills = skillEngine::searchSkills
        ).registerAll()
        register(ExperienceTool(experiences, programEvents, scope = {
            toolTurnServices.requireCurrent().sessionContext.let {
                com.droidance.core.agent.event.TurnEventScope(it.threadId, it.turnId)
            }
        }, invocationId = { requireNotNull(kotlinx.coroutines.currentCoroutineContext()[ToolInvocation]).callId },
            maxChars = { ruleConfigManager.harnessPolicy().memoryContext.experienceMaxChars },
            installedVersions = experiences::installedVersions,
            description = ruleConfigManager.readMarkdownSection("memory_policy.md", "experience_tool")))
        SkillToolRegistrar(
            experienceSnapshot = experiences::snapshotForSkill,
            register = register, engine = skillEngine,
            rules = { ruleConfigManager.readMarkdownSection("skills.md", it) },
            availableCapabilities = {
                executionContextStore.current()?.let { ToolCatalog.operatorToolNamesFor(it.mode, it.space) }
                    ?: ToolCatalog.localKnowledgeToolNames
            },
            session = { toolTurnServices.requireCurrent().sessionContext },
            events = programEvents, blobs = programBlobs,
            runProgram = programTool::executeSkill,
            readLearning = operationRecorder::readLearningSource
        ).registerAll()

        MemoryToolRegistrar(register) { updates ->
            toolTurnServices.requireCurrent().memory.applyMemoryUpdates(updates)
        }.registerAll()

    }
}
