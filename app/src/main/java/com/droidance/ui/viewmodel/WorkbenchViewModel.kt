// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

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
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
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
import dagger.hilt.android.lifecycle.HiltViewModel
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

enum class WorkbenchTab {
    CODE,
    KNOWLEDGE,
    EVALUATION,
    APPROVALS
}

enum class WorkbenchNoticeKind {
    SAVED,
    SNAPSHOT_CREATED,
    REVISION_RESTORED,
    FILE_DELETED,
    KNOWLEDGE_SAVED,
    MCP_SAVED,
    MCP_DISCOVERED,
    SUBAGENT_RETRIED,
    SUBAGENT_CANCELED,
    EVALUATION_SAVED,
    EVALUATION_REMOVED,
    BASELINE_ACCEPTED,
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
    val tab: WorkbenchTab = WorkbenchTab.CODE,
    val loading: Boolean = true,
    val code: CodeWorkbenchState = CodeWorkbenchState(),
    val knowledgeRecords: List<DeviceKnowledgeRecord> = emptyList(),
    val evaluations: EvaluationLedgerState = EvaluationLedgerState(),
    val approvalRules: List<ToolCapabilityRule> = emptyList(),
    val pendingApproval: UserInteractionRequest? = null,
    val mcpRegistry: McpRegistryState = McpRegistryState(),
    val subagentRuns: List<SubagentRunRecord> = emptyList(),
    val mcpTest: McpToolTestState = McpToolTestState()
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
    private val codingWorkspace: CodingWorkspaceService,
    private val knowledgeRepository: LocalDeviceKnowledgeRepository,
    private val evaluationRepository: LocalEvaluationRepository,
    private val ruleConfigManager: RuleConfigManager,
    private val agentRuntime: AgentRuntime,
    private val mcpRepository: McpRepository,
    private val subagentRunRepository: SubagentRunRepository,
    private val subagentExecutionService: SubagentExecutionService
) : ViewModel() {
    private val _state = MutableStateFlow(WorkbenchUiState())
    val state: StateFlow<WorkbenchUiState> = _state.asStateFlow()

    private val _notices = MutableSharedFlow<WorkbenchNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<WorkbenchNotice> = _notices.asSharedFlow()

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
    }

    fun selectTab(tab: WorkbenchTab) {
        _state.update { it.copy(tab = tab) }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true) }
            runAction {
                knowledgeRepository.refresh()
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
                        evaluations = evaluations,
                        approvalRules = rules,
                        mcpRegistry = mcpRepository.state.value,
                        subagentRuns = subagentRunRepository.state.value.runs
                    )
                }
            }
            _state.update { it.copy(loading = false) }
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
}
