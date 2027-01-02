// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidance.agent.AgentRuntime
import com.droidance.coding.CodingWorkspaceService
import com.droidance.config.RuleConfigManager
import com.droidance.core.agent.UserInteractionKind
import com.droidance.core.agent.UserInteractionRequest
import com.droidance.core.agent.UserInteractionState
import com.droidance.core.agent.coding.CodingDiffResult
import com.droidance.core.agent.coding.CodingFileInfo
import com.droidance.core.agent.coding.CodingProject
import com.droidance.core.agent.coding.CodingRevision
import com.droidance.core.agent.coding.CodingVersionConflictException
import com.droidance.core.agent.config.ToolCapabilityRule
import com.droidance.core.agent.evaluation.EvaluationCaseDefinition
import com.droidance.core.agent.evaluation.EvaluationLedgerState
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.config.TokenUsageRepository
import com.droidance.config.TokenUsageTotals
import com.droidance.config.ModelCostAnalytics
import com.droidance.config.ModelCostSummary
import com.droidance.config.ModelFallbackChain
import com.droidance.config.ModelTurnObservation
import com.droidance.core.agent.AgentState
import com.droidance.core.agent.event.AgentThreadReadModel
import com.droidance.core.agent.event.TurnReadModelState
import com.droidance.core.agent.event.TurnReadModel
import com.droidance.core.device.permission.PendingPermissionRequest
import com.droidance.core.device.permission.PermissionBroker
import com.droidance.core.knowledge.device.DeviceKnowledgeKind
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.core.knowledge.device.DeviceKnowledgeStatus
import com.droidance.evaluation.LocalEvaluationRepository
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import com.droidance.orchestration.mcp.McpRegistryState
import com.droidance.orchestration.mcp.McpRepository
import com.droidance.orchestration.mcp.McpServerRecord
import com.droidance.orchestration.mcp.McpException
import com.droidance.orchestration.mcp.McpToolApprovalMode
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.orchestration.SubagentExecutionService
import com.droidance.orchestration.SubagentRunRepository
import com.droidance.privacy.AppPrivacyPolicy
import com.droidance.privacy.AppPrivacyPolicyManager
import com.droidance.remote.RemoteWorkerConfig
import com.droidance.remote.RemoteWorkerManager
import com.droidance.settings.ProviderConfigManager
import com.droidance.voicecontacts.LocalVoiceContactRepository
import com.droidance.voicecontacts.VoiceContactDictionary
import com.droidance.voicecontacts.VoiceContactImportException
import com.droidance.voicecontacts.VoiceContactImportReason
import com.droidance.voicecontacts.VoiceContactImportMode
import com.droidance.voicecontacts.VoiceContactImportPreview
import com.droidance.voicecontacts.VoiceContactLimits
import com.droidance.voicecontacts.VoiceContactSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WorkbenchTab {
    TASKS,
    NOTIFICATIONS,
    CODE,
    KNOWLEDGE,
    EVALUATION,
    MODELS,
    APPROVALS
}

enum class WorkbenchNoticeKind {
    SAVED,
    SNAPSHOT_CREATED,
    REVISION_RESTORED,
    FILE_DELETED,
    KNOWLEDGE_SAVED,
    VOICE_CONTACTS_IMPORTED,
    VOICE_CONTACTS_CLEARED,
    VOICE_CONTACTS_ERROR,
    MCP_SAVED,
    MCP_DISCOVERED,
    SUBAGENT_RETRIED,
    SUBAGENT_CANCELED,
    EVALUATION_SAVED,
    EVALUATION_REMOVED,
    BASELINE_ACCEPTED,
    PRIVACY_POLICY_SAVED,
    PRIVACY_POLICY_REMOVED,
    REMOTE_WORKER_SAVED,
    REMOTE_WORKER_REMOVED,
    CONFLICT,
    ERROR
}

data class WorkbenchNotice(
    val kind: WorkbenchNoticeKind,
    val detail: String? = null
)

data class CodeWorkbenchState(
    val projects: List<CodingProject> = emptyList(),
    val activeProjectId: String? = null,
    val files: List<CodingFileInfo> = emptyList(),
    val selectedPath: String? = null,
    val selectedContent: String = "",
    val selectedOriginalContent: String = "",
    val selectedSha256: String? = null,
    val selectedReadOnly: Boolean = false,
    val diff: CodingDiffResult? = null,
    val revisions: List<CodingRevision> = emptyList()
) {
    val isDirty: Boolean get() = selectedPath != null && selectedContent != selectedOriginalContent
}

data class WorkbenchUiState(
    val tab: WorkbenchTab = WorkbenchTab.TASKS,
    val loading: Boolean = true,
    val code: CodeWorkbenchState = CodeWorkbenchState(),
    val knowledgeRecords: List<DeviceKnowledgeRecord> = emptyList(),
    val voiceContacts: VoiceContactSummary = VoiceContactSummary(),
    val voiceContactPreview: VoiceContactImportPreview? = null,
    val voiceContactBusy: Boolean = false,
    val evaluations: EvaluationLedgerState = EvaluationLedgerState(),
    val approvalRules: List<ToolCapabilityRule> = emptyList(),
    val pendingApproval: UserInteractionRequest? = null,
    val mcpRegistry: McpRegistryState = McpRegistryState(),
    val subagentRuns: List<SubagentRunRecord> = emptyList(),
    val mcpTest: McpToolTestState = McpToolTestState(),
    val privacyPolicies: List<AppPrivacyPolicy> = emptyList(),
    val remoteWorkers: List<RemoteWorkerConfig> = emptyList()
)

enum class TaskDashboardStatus {
    RUNNING,
    WAITING_USER,
    FAILED,
    INTERRUPTED,
    DONE,
    IDLE
}

data class TaskDashboardItem(
    val threadId: String,
    val turnId: String?,
    val title: String,
    val summary: String,
    val status: TaskDashboardStatus,
    val durationMs: Long,
    val tokens: TokenUsageTotals,
    val artifactCount: Int,
    val updatedAtMs: Long
)

data class TaskDashboardState(
    val loading: Boolean = true,
    val tasks: List<TaskDashboardItem> = emptyList(),
    val activeCount: Int = 0,
    val needsAttentionCount: Int = 0,
    val totalTokens: Long = 0L,
    val totalCalls: Long = 0L,
    val pendingApprovalThreadId: String? = null,
    val pendingApprovalTurnId: String? = null,
    val pendingApprovalReason: String? = null
)

data class McpToolTestHistoryItem(
    val serverId: String,
    val toolName: String,
    val requestJson: String,
    val resultText: String?,
    val isError: Boolean,
    val durationMs: Long,
    val recordedAtMs: Long
)

data class McpToolTestState(
    val serverId: String? = null,
    val toolName: String? = null,
    val requestJson: String = "{}",
    val running: Boolean = false,
    val resultText: String? = null,
    val structuredContent: String? = null,
    val isError: Boolean? = null,
    val durationMs: Long? = null,
    val error: String? = null,
    val history: List<McpToolTestHistoryItem> = emptyList()
)

@HiltViewModel
class WorkbenchViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val codingWorkspace: CodingWorkspaceService,
    private val knowledgeRepository: LocalDeviceKnowledgeRepository,
    private val voiceContactRepository: LocalVoiceContactRepository,
    private val evaluationRepository: LocalEvaluationRepository,
    private val ruleConfigManager: RuleConfigManager,
    private val agentRuntime: AgentRuntime,
    private val mcpRepository: McpRepository,
    private val subagentRunRepository: SubagentRunRepository,
    private val subagentExecutionService: SubagentExecutionService,
    private val history: ConversationHistoryRepository,
    private val tokenUsageRepository: TokenUsageRepository,
    private val permissionBroker: PermissionBroker,
    private val privacyPolicyManager: AppPrivacyPolicyManager,
    private val remoteWorkerManager: RemoteWorkerManager,
    private val providerConfigManager: ProviderConfigManager
) : ViewModel() {
    private val _state = MutableStateFlow(WorkbenchUiState())
    val state: StateFlow<WorkbenchUiState> = _state.asStateFlow()
    private val _taskDashboard = MutableStateFlow(TaskDashboardState())
    val taskDashboard: StateFlow<TaskDashboardState> = _taskDashboard.asStateFlow()
    private val _modelCost = MutableStateFlow(ModelCostSummary())
    val modelCost: StateFlow<ModelCostSummary> = _modelCost.asStateFlow()

    private val _notices = MutableSharedFlow<WorkbenchNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<WorkbenchNotice> = _notices.asSharedFlow()
    private var pendingVoiceImportContent: String? = null
    private val checkedOutdatedPlaybooks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var latestThreads: List<AgentThreadReadModel> = emptyList()
    private var latestUsage: List<TokenUsageRepository.DailyUsage> = emptyList()

    init {
        refresh()
        viewModelScope.launch {
            subagentRunRepository.state.collect { runState ->
                _state.update { it.copy(subagentRuns = runState.runs) }
            }
        }
        viewModelScope.launch {
            agentRuntime.userInteractionRequest.filterNotNull().collect { request ->
                _state.update {
                    it.copy(
                        pendingApproval = request.takeIf {
                            it.kind == UserInteractionKind.HIGH_RISK_CONFIRMATION &&
                                it.state == UserInteractionState.PENDING
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            privacyPolicyManager.policies.collect { policies ->
                _state.update { it.copy(privacyPolicies = policies) }
            }
        }
        viewModelScope.launch {
            remoteWorkerManager.workers.collect { workers ->
                _state.update { it.copy(remoteWorkers = workers) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(
                history.threads(),
                tokenUsageRepository.records
            ) { snapshot, usage -> snapshot.value.orEmpty() to usage }
                .collect { (threads, usage) ->
                    latestThreads = threads
                    latestUsage = usage
                    updateModelCost(threads, usage)
                }
        }
        val attention = kotlinx.coroutines.flow.combine(
            agentRuntime.state,
            agentRuntime.currentConversationId,
            agentRuntime.userInteractionRequest,
            permissionBroker.pendingRequest
        ) { state, conversationId, interaction, permission ->
            DashboardAttention(state, conversationId, interaction, permission)
        }
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(
                history.threads(),
                tokenUsageRepository.turnRecords,
                attention
            ) { snapshot, usage, runtime ->
                buildTaskDashboard(snapshot.value.orEmpty(), usage, runtime)
            }.collect { dashboard ->
                _taskDashboard.value = dashboard
            }
        }
    }

    private data class DashboardAttention(
        val state: AgentState,
        val currentConversationId: String?,
        val interaction: UserInteractionRequest?,
        val permission: PendingPermissionRequest?
    )

    private fun buildTaskDashboard(
        threads: List<AgentThreadReadModel>,
        usage: List<TokenUsageRepository.TurnUsage>,
        runtime: DashboardAttention
    ): TaskDashboardState {
        val now = System.currentTimeMillis()
        val usageByTurn = usage.associateBy { it.threadId to it.turnId }
        val items = threads.mapNotNull { thread ->
            val latest = thread.turns.maxByOrNull(TurnReadModel::startedAt) ?: return@mapNotNull null
            val userText = thread.conversation.entries.asReversed()
                .firstOrNull { it.turnId == latest.turnId && it.kind.name == "USER_MESSAGE" }
                ?.text?.trim().orEmpty()
            val active = runtime.currentConversationId == thread.metadata.threadId && runtime.state != AgentState.IDLE
            val status = when {
                active && runtime.state == AgentState.WAITING_PERMISSION -> TaskDashboardStatus.WAITING_USER
                active -> TaskDashboardStatus.RUNNING
                latest.terminalStatus == "done" -> TaskDashboardStatus.DONE
                latest.terminalStatus in setOf("cancelled", "interrupted", "need_more_info") -> TaskDashboardStatus.INTERRUPTED
                latest.terminalStatus in setOf("error", "failed") -> TaskDashboardStatus.FAILED
                else -> TaskDashboardStatus.IDLE
            }
            val completedAt = latest.completedAt
            val duration = if (completedAt != null && completedAt >= latest.startedAt) {
                completedAt - latest.startedAt
            } else if (active) {
                (now - latest.startedAt).coerceAtLeast(0L)
            } else {
                thread.activityByTurn[latest.turnId]?.activeDurationMillis ?: 0L
            }
            val attachments = thread.toolDetails.values
                .filter { it.turnId == latest.turnId }
                .sumOf { it.attachments.size }
            val resultCards = thread.resultCards.filter { it.turnId == latest.turnId }
                .sumOf { it.items.size }
            val reported = thread.conversation.entries.count {
                it.turnId == latest.turnId && it.kind.name == "ASSISTANT_STAGE_RESULT"
            }
            TaskDashboardItem(
                threadId = thread.metadata.threadId,
                turnId = latest.turnId,
                title = thread.metadata.title.ifBlank { userText.take(80).ifBlank { "Droidance task" } },
                summary = (thread.metadata.summary ?: userText).trim().take(240),
                status = status,
                durationMs = duration,
                tokens = usageByTurn[thread.metadata.threadId to latest.turnId]?.totals ?: TokenUsageTotals(),
                artifactCount = attachments + resultCards + reported,
                updatedAtMs = thread.metadata.lastActivityAt
            )
        }.sortedByDescending(TaskDashboardItem::updatedAtMs)
        val totals = items.fold(TokenUsageTotals()) { acc, item -> acc + item.tokens }
        val interaction = runtime.interaction?.takeIf { it.state == UserInteractionState.PENDING }
        val permission = runtime.permission
        return TaskDashboardState(
            loading = false,
            tasks = items,
            activeCount = items.count { it.status == TaskDashboardStatus.RUNNING },
            needsAttentionCount = items.count {
                it.status in setOf(TaskDashboardStatus.WAITING_USER, TaskDashboardStatus.FAILED, TaskDashboardStatus.INTERRUPTED)
            },
            totalTokens = totals.totalTokens,
            totalCalls = totals.calls,
            pendingApprovalThreadId = interaction?.conversationId ?: runtime.currentConversationId,
            pendingApprovalTurnId = interaction?.turnId,
            pendingApprovalReason = interaction?.reason ?: permission?.reason
        )
    }

    fun selectTab(tab: WorkbenchTab) {
        _state.update { it.copy(tab = tab) }
        if (tab == WorkbenchTab.MODELS) {
            viewModelScope.launch(Dispatchers.IO) { updateModelCost(latestThreads, latestUsage) }
        }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true) }
            runAction {
                knowledgeRepository.refresh()
                markOutdatedPlaybooks()
                runCatching { voiceContactRepository.refresh() }
                val codingState = codingWorkspace.workspace.state()
                val activeProject = codingState.activeProjectId
                val code = loadCodeState(activeProject, preferredPath = null)
                val evaluations = evaluationRepository.snapshot()
                val rules = ruleConfigManager.harnessPolicy().toolSafety.capabilityRules
                _state.update {
                    it.copy(
                        loading = false,
                        code = code,
                        knowledgeRecords = knowledgeRepository.state.value.records,
                        voiceContacts = voiceContactRepository.state.value.summary,
                        voiceContactBusy = false,
                        evaluations = evaluations,
                        approvalRules = rules,
                        mcpRegistry = mcpRepository.state.value,
                        subagentRuns = subagentRunRepository.state.value.runs
                    )
                }
            }
            _state.update { it.copy(loading = false) }
            updateModelCost(latestThreads, latestUsage)
        }
    }

    private fun updateModelCost(
        threads: List<AgentThreadReadModel>,
        usage: List<TokenUsageRepository.DailyUsage>
    ) {
        val allConfigs = runCatching { providerConfigManager.getAllConfigs() }.getOrDefault(emptyList())
        val enabledConfigs = runCatching { providerConfigManager.getEnabledConfigs() }.getOrDefault(emptyList())
        val providerNames = allConfigs.associate { it.id to it.name }
        val fallbackChains = enabledConfigs.mapNotNull { config ->
            val baseIndex = config.models.indexOf(config.defaultModel).let { if (it >= 0) it else 0 }
            val ordered = if (config.models.isEmpty()) {
                listOfNotNull(config.defaultModel.takeIf(String::isNotBlank))
            } else {
                config.models.drop(baseIndex).filter(String::isNotBlank).distinct()
            }
            if (ordered.isEmpty()) return@mapNotNull null
            val defaultModel = ordered.first()
            val current = runCatching { providerConfigManager.getCurrentModel(config) }
                .getOrDefault(defaultModel).ifBlank { defaultModel }
            ModelFallbackChain(
                providerId = config.id,
                providerName = config.name.ifBlank { config.id },
                defaultModel = defaultModel,
                models = ordered,
                currentModel = current,
                downgraded = current != defaultModel
            )
        }
        val observations = threads.flatMap { thread ->
            thread.turns.mapNotNull { turn ->
                if (turn.state != TurnReadModelState.TERMINAL) return@mapNotNull null
                val completedAt = turn.completedAt
                val duration = if (completedAt != null && completedAt >= turn.startedAt) {
                    completedAt - turn.startedAt
                } else {
                    thread.activityByTurn[turn.turnId]?.activeDurationMillis
                }
                ModelTurnObservation(
                    providerId = turn.modelSessionIdentity.providerId,
                    modelId = turn.modelSessionIdentity.modelId,
                    terminalStatus = turn.terminalStatus,
                    durationMs = duration,
                    diagnosticCode = turn.terminalDiagnosticCode
                )
            }
        }
        _modelCost.value = ModelCostAnalytics.build(
            dailyUsage = usage,
            turns = observations,
            providerNames = providerNames,
            fallbackChains = fallbackChains
        )
    }

    fun upsertPrivacyPolicy(policy: AppPrivacyPolicy) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                privacyPolicyManager.upsert(policy)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.PRIVACY_POLICY_SAVED))
            }
        }
    }

    fun deletePrivacyPolicy(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                privacyPolicyManager.delete(packageName)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.PRIVACY_POLICY_REMOVED))
            }
        }
    }

    fun saveRemoteWorker(worker: RemoteWorkerConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                remoteWorkerManager.upsert(worker)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.REMOTE_WORKER_SAVED))
            }
        }
    }

    fun deleteRemoteWorker(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                remoteWorkerManager.delete(id)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.REMOTE_WORKER_REMOVED))
            }
        }
    }

    fun setRemoteWorkerEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction { remoteWorkerManager.setEnabled(id, enabled) }
        }
    }

    private suspend fun markOutdatedPlaybooks() {
        val candidates = knowledgeRepository.state.value.records.filter { record ->
            record.kind == DeviceKnowledgeKind.WORKFLOW &&
                !record.appVersion.isNullOrBlank() &&
                record.status != DeviceKnowledgeStatus.STALE &&
                record.status != DeviceKnowledgeStatus.ARCHIVED
        }
        candidates.forEach { record ->
            val packageName = record.packageName ?: return@forEach
            val installedVersion = runCatching {
                val info = appContext.packageManager.getPackageInfo(packageName, 0)
                "${info.versionName.orEmpty().ifBlank { "unknown" }}(${info.longVersionCode})"
            }.getOrNull() ?: "not installed"
            if (installedVersion == record.appVersion) return@forEach
            val key = "${record.id}@${record.appVersion}->$installedVersion"
            if (!checkedOutdatedPlaybooks.add(key)) return@forEach
            runCatching {
                knowledgeRepository.markStale(
                    id = record.id,
                    note = "App version changed: recorded ${record.appVersion}, installed $installedVersion"
                )
            }
        }
    }

    fun createProject(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                val project = codingWorkspace.workspace.createProject(name)
                refreshCode(project.id, preferredPath = null)
            }
        }
    }

    fun selectProject(projectId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                codingWorkspace.workspace.selectProject(projectId)
                refreshCode(projectId, preferredPath = null)
            }
        }
    }

    fun selectFile(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction { loadSelectedFile(path) }
        }
    }

    fun updateSelectedContent(content: String) {
        _state.update { current ->
            current.copy(code = current.code.copy(selectedContent = content))
        }
    }

    fun saveSelectedFile() {
        viewModelScope.launch(Dispatchers.IO) {
            val code = _state.value.code
            val projectId = code.activeProjectId ?: return@launch
            val path = code.selectedPath ?: return@launch
            if (code.selectedReadOnly) return@launch
            try {
                codingWorkspace.workspace.writeFile(
                    projectId = projectId,
                    path = path,
                    text = code.selectedContent,
                    expectedSha256 = code.selectedSha256
                )
                refreshCode(projectId, preferredPath = path)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.SAVED))
            } catch (error: CodingVersionConflictException) {
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.CONFLICT,
                        error.currentSha256?.take(10)
                    )
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                emitError(error)
            }
        }
    }

    fun reloadSelectedFile() {
        val path = _state.value.code.selectedPath ?: return
        selectFile(path)
    }

    fun deleteSelectedFile() {
        viewModelScope.launch(Dispatchers.IO) {
            val code = _state.value.code
            val projectId = code.activeProjectId ?: return@launch
            val path = code.selectedPath ?: return@launch
            val sha = code.selectedSha256 ?: return@launch
            runAction {
                codingWorkspace.workspace.deleteFile(projectId, path, sha)
                refreshCode(projectId, preferredPath = null)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.FILE_DELETED))
            }
        }
    }

    fun refreshDiff() {
        viewModelScope.launch(Dispatchers.IO) {
            val projectId = _state.value.code.activeProjectId ?: return@launch
            runAction {
                val diff = codingWorkspace.workspace.diff(projectId)
                _state.update { current ->
                    current.copy(code = current.code.copy(diff = diff))
                }
            }
        }
    }

    fun createSnapshot(message: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val projectId = _state.value.code.activeProjectId ?: return@launch
            val selected = _state.value.code.selectedPath
            runAction {
                codingWorkspace.workspace.snapshot(projectId, message)
                refreshCode(projectId, preferredPath = selected)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.SNAPSHOT_CREATED))
            }
        }
    }

    fun restoreRevision(revisionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val projectId = _state.value.code.activeProjectId ?: return@launch
            runAction {
                codingWorkspace.workspace.restoreRevision(projectId, revisionId)
                refreshCode(projectId, preferredPath = null)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.REVISION_RESTORED))
            }
        }
    }

    fun upsertKnowledge(record: DeviceKnowledgeRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                knowledgeRepository.upsert(record)
                _state.update { it.copy(knowledgeRecords = knowledgeRepository.state.value.records) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.KNOWLEDGE_SAVED))
            }
        }
    }

    fun verifyKnowledge(id: String) = verifyKnowledge(listOf(id))

    fun verifyKnowledge(ids: List<String>) {
        knowledgeAction {
            knowledgeRepository.verifyAll(ids, listOf("manual:workbench"))
        }
    }

    fun staleKnowledge(id: String) {
        knowledgeAction { knowledgeRepository.markStale(id) }
    }

    fun archiveKnowledge(id: String) {
        knowledgeAction { knowledgeRepository.archive(id) }
    }

    fun rejectKnowledge(id: String, reason: String) {
        knowledgeAction { knowledgeRepository.reject(id, reason) }
    }

    fun mergeKnowledge(sourceId: String, targetId: String) {
        knowledgeAction { knowledgeRepository.merge(sourceId, targetId) }
    }

    fun deleteKnowledge(id: String) {
        knowledgeAction { knowledgeRepository.delete(id) }
    }

    fun previewVoiceContactImport(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(voiceContactBusy = true) }
            try {
                val content = withContext(Dispatchers.IO) { readVoiceContactDocument(uri) }
                val parsed = withContext(Dispatchers.IO) { VoiceContactDictionary.parse(content) }
                pendingVoiceImportContent = content
                _state.update {
                    it.copy(
                        voiceContactPreview = parsed.preview,
                        voiceContactBusy = false
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: VoiceContactImportException) {
                pendingVoiceImportContent = null
                _state.update { it.copy(voiceContactPreview = null, voiceContactBusy = false) }
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR,
                        error.reason.name.lowercase()
                    )
                )
            } catch (error: Exception) {
                pendingVoiceImportContent = null
                _state.update { it.copy(voiceContactPreview = null, voiceContactBusy = false) }
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR,
                        "read_failed"
                    )
                )
            }
        }
    }

    fun confirmVoiceContactImport(mode: VoiceContactImportMode) {
        val content = pendingVoiceImportContent ?: return
        viewModelScope.launch {
            _state.update { it.copy(voiceContactBusy = true) }
            try {
                val imported = withContext(Dispatchers.IO) {
                    voiceContactRepository.importContent(content, mode)
                }
                pendingVoiceImportContent = null
                _state.update {
                    it.copy(
                        voiceContacts = imported.summary,
                        voiceContactPreview = null,
                        voiceContactBusy = false
                    )
                }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.VOICE_CONTACTS_IMPORTED))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: VoiceContactImportException) {
                _state.update { it.copy(voiceContactBusy = false) }
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR,
                        error.reason.name.lowercase()
                    )
                )
            } catch (error: Exception) {
                _state.update { it.copy(voiceContactBusy = false) }
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR,
                        "operation_failed"
                    )
                )
            }
        }
    }

    fun cancelVoiceContactImport() {
        if (_state.value.voiceContactBusy) return
        pendingVoiceImportContent = null
        _state.update { it.copy(voiceContactPreview = null) }
    }

    fun clearVoiceContacts() {
        viewModelScope.launch {
            _state.update { it.copy(voiceContactBusy = true) }
            try {
                withContext(Dispatchers.IO) { voiceContactRepository.clear() }
                pendingVoiceImportContent = null
                _state.update {
                    it.copy(
                        voiceContacts = voiceContactRepository.state.value.summary,
                        voiceContactPreview = null,
                        voiceContactBusy = false
                    )
                }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.VOICE_CONTACTS_CLEARED))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _state.update { it.copy(voiceContactBusy = false) }
                _notices.tryEmit(
                    WorkbenchNotice(
                        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR,
                        "operation_failed"
                    )
                )
            }
        }
    }

    fun upsertEvaluationCase(evaluationCase: EvaluationCaseDefinition) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                evaluationRepository.upsertCase(evaluationCase)
                _state.update { it.copy(evaluations = evaluationRepository.snapshot()) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.EVALUATION_SAVED))
            }
        }
    }

    fun deleteEvaluationCase(caseId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                evaluationRepository.deleteCase(caseId)
                _state.update { it.copy(evaluations = evaluationRepository.snapshot()) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.EVALUATION_REMOVED))
            }
        }
    }

    fun reevaluateLatest() {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                evaluationRepository.reevaluateLatest()
                _state.update { it.copy(evaluations = evaluationRepository.snapshot()) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.EVALUATION_SAVED))
            }
        }
    }

    fun acceptBaseline(caseId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                evaluationRepository.acceptLatestAsBaseline(caseId)
                _state.update { it.copy(evaluations = evaluationRepository.snapshot()) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.BASELINE_ACCEPTED))
            }
        }
    }

    fun respondToApproval(requestId: String, decision: ToolApprovalDecision) {
        agentRuntime.respondToHighRiskConfirmation(requestId, decision)
    }

    fun newMcpServerId(): String = mcpRepository.newServerId()

    fun saveMcpServer(server: McpServerRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                mcpRepository.saveServer(server)
                _state.update { it.copy(mcpRegistry = mcpRepository.state.value) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.MCP_SAVED))
            }
        }
    }

    fun deleteMcpServer(serverId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                mcpRepository.deleteServer(serverId)
                _state.update { it.copy(mcpRegistry = mcpRepository.state.value) }
            }
        }
    }

    fun discoverMcpTools(serverId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                mcpRepository.discoverTools(serverId)
                _state.update { it.copy(mcpRegistry = mcpRepository.state.value) }
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.MCP_DISCOVERED))
            }
        }
    }

    fun setMcpToolApprovalMode(
        serverId: String,
        toolName: String,
        mode: McpToolApprovalMode
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                mcpRepository.updateToolApprovalMode(serverId, toolName, mode)
                _state.update { it.copy(mcpRegistry = mcpRepository.state.value) }
            }
        }
    }

    fun runMcpToolTest(serverId: String, toolName: String, argumentsJson: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val parsed = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(argumentsJson)
                    as kotlinx.serialization.json.JsonObject
            }.getOrNull()
            if (parsed == null) {
                _state.update { current ->
                    current.copy(
                        mcpTest = current.mcpTest.copy(
                            serverId = serverId,
                            toolName = toolName,
                            requestJson = argumentsJson,
                            running = false,
                            resultText = null,
                            isError = true,
                            error = "Arguments must be a JSON object"
                        )
                    )
                }
                return@launch
            }
            val started = android.os.SystemClock.elapsedRealtime()
            _state.update { current ->
                current.copy(
                    mcpTest = current.mcpTest.copy(
                        serverId = serverId,
                        toolName = toolName,
                        requestJson = argumentsJson,
                        running = true,
                        resultText = null,
                        structuredContent = null,
                        isError = null,
                        durationMs = null,
                        error = null
                    )
                )
            }
            try {
                val output = mcpRepository.callTool(serverId, toolName, parsed)
                val duration = android.os.SystemClock.elapsedRealtime() - started
                val historyItem = McpToolTestHistoryItem(
                    serverId = serverId,
                    toolName = toolName,
                    requestJson = argumentsJson,
                    resultText = output.text,
                    isError = output.isError,
                    durationMs = duration,
                    recordedAtMs = System.currentTimeMillis()
                )
                _state.update { current ->
                    current.copy(
                        mcpRegistry = mcpRepository.state.value,
                        mcpTest = current.mcpTest.copy(
                            running = false,
                            resultText = output.text,
                            structuredContent = output.structuredContent,
                            isError = output.isError,
                            durationMs = duration,
                            error = if (output.isError) output.text.take(300) else null,
                            history = (listOf(historyItem) + current.mcpTest.history).take(10)
                        )
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val duration = android.os.SystemClock.elapsedRealtime() - started
                val message = error.message?.take(300)
                    ?: if (error is McpException) error.code else error.javaClass.simpleName
                val historyItem = McpToolTestHistoryItem(
                    serverId = serverId,
                    toolName = toolName,
                    requestJson = argumentsJson,
                    resultText = null,
                    isError = true,
                    durationMs = duration,
                    recordedAtMs = System.currentTimeMillis()
                )
                _state.update { current ->
                    current.copy(
                        mcpRegistry = mcpRepository.state.value,
                        mcpTest = current.mcpTest.copy(
                            running = false,
                            resultText = null,
                            structuredContent = null,
                            isError = true,
                            durationMs = duration,
                            error = message,
                            history = (listOf(historyItem) + current.mcpTest.history).take(10)
                        )
                    )
                }
            }
        }
    }

    fun cancelSubagentRun(runId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                if (subagentRunRepository.cancel(runId)) {
                    _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.SUBAGENT_CANCELED))
                }
            }
        }
    }

    fun retrySubagentRun(run: SubagentRunRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                subagentExecutionService.retry(run)
                _notices.tryEmit(WorkbenchNotice(WorkbenchNoticeKind.SUBAGENT_RETRIED))
            }
        }
    }

    private fun knowledgeAction(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            runAction {
                block()
                _state.update { it.copy(knowledgeRecords = knowledgeRepository.state.value.records) }
            }
        }
    }

    private suspend fun refreshCode(projectId: String?, preferredPath: String?) {
        val code = loadCodeState(projectId, preferredPath)
        _state.update { it.copy(code = code, loading = false) }
    }

    private suspend fun loadCodeState(
        projectId: String?,
        preferredPath: String?
    ): CodeWorkbenchState {
        val codingState = codingWorkspace.workspace.state()
        val active = projectId?.takeIf { requested ->
            codingState.projects.any { it.id == requested }
        } ?: codingState.activeProjectId
        val files = active?.let { codingWorkspace.workspace.listFiles(it) }.orEmpty()
        val diff = active?.let { codingWorkspace.workspace.diff(it) }
        val revisions = active?.let { codingWorkspace.workspace.history(it) }.orEmpty()
        val selected = preferredPath?.takeIf { path -> files.any { it.path == path } }
        var content = ""
        var original = ""
        var sha: String? = null
        var readOnly = false
        if (active != null && selected != null) {
            val read = codingWorkspace.workspace.readFile(
                projectId = active,
                path = selected,
                offset = 0,
                maxChars = 20_000
            )
            content = read.text
            original = read.text
            sha = read.sha256
            readOnly = read.hasMore
        }
        return CodeWorkbenchState(
            projects = codingState.projects,
            activeProjectId = active,
            files = files,
            selectedPath = selected,
            selectedContent = content,
            selectedOriginalContent = original,
            selectedSha256 = sha,
            selectedReadOnly = readOnly,
            diff = diff,
            revisions = revisions
        )
    }

    private suspend fun loadSelectedFile(path: String) {
        val active = _state.value.code.activeProjectId ?: return
        val file = codingWorkspace.workspace.readFile(
            projectId = active,
            path = path,
            offset = 0,
            maxChars = 20_000
        )
        _state.update { current ->
            current.copy(
                code = current.code.copy(
                    selectedPath = path,
                    selectedContent = file.text,
                    selectedOriginalContent = file.text,
                    selectedSha256 = file.sha256,
                    selectedReadOnly = file.hasMore
                )
            )
        }
    }

    private suspend fun runAction(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: CodingVersionConflictException) {
            _notices.tryEmit(
                WorkbenchNotice(
                    WorkbenchNoticeKind.CONFLICT,
                    error.currentSha256?.take(10)
                )
            )
        } catch (error: Exception) {
            emitError(error)
        }
    }

    private fun emitError(error: Exception) {
        _notices.tryEmit(
            WorkbenchNotice(
                kind = WorkbenchNoticeKind.ERROR,
                detail = error.message?.take(180)
            )
        )
    }

    private fun readVoiceContactDocument(uri: Uri): String {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw java.io.IOException("VOICE_CONTACTS_READ_FAILED")
        val bytes = input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (output.size() + count > VoiceContactLimits.MAX_IMPORT_BYTES) {
                    throw VoiceContactImportException(VoiceContactImportReason.TOO_LARGE)
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return bytes.toString(Charsets.UTF_8)
    }
}
