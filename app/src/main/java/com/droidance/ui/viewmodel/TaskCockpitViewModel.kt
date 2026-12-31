// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidance.R
import com.droidance.agent.AgentRuntime
import com.droidance.agent.ConversationTaskController
import com.droidance.agent.device.VirtualSpaceManager
import com.droidance.agent.device.VirtualSpaceViewerLauncher
import com.droidance.core.agent.AgentState
import com.droidance.core.agent.MessageSource
import com.droidance.core.agent.TurnRequest
import com.droidance.core.agent.UserInteractionKind
import com.droidance.core.agent.UserInteractionRequest
import com.droidance.core.agent.UserInteractionState
import com.droidance.core.agent.blob.BlobStore
import com.droidance.core.agent.event.AgentThreadProjectionResult
import com.droidance.core.agent.event.ConversationEntryKind
import com.droidance.core.agent.event.DetailAttachmentReadModel
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import com.droidance.orchestration.SubagentExecutionService
import com.droidance.orchestration.SubagentRunRepository
import com.droidance.ui.execution.TurnPresentationUiState
import com.droidance.ui.execution.segmentPresentations
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TaskCockpitTab {
    OVERVIEW,
    TOOLS,
    APPROVALS,
    SUBAGENTS,
    KNOWLEDGE
}

data class TaskCockpitUiState(
    val loading: Boolean = true,
    val historyUnavailable: Boolean = false,
    val goal: String = "",
    val segments: List<TurnPresentationUiState> = emptyList(),
    val presentation: TurnPresentationUiState? = null,
    val active: Boolean = false,
    val paused: Boolean = false,
    val currentAction: String = "",
    val pendingInteraction: UserInteractionRequest? = null,
    val subagentRuns: List<SubagentRunRecord> = emptyList(),
    val usedKnowledge: List<DeviceKnowledgeRecord> = emptyList(),
    val canOpenVirtualSpace: Boolean = false
)

@HiltViewModel
class TaskCockpitViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val history: ConversationHistoryRepository,
    private val agentRuntime: AgentRuntime,
    private val conversationTasks: ConversationTaskController,
    private val virtualSpaceManager: VirtualSpaceManager,
    private val virtualSpaceViewerLauncher: VirtualSpaceViewerLauncher,
    private val subagentRunRepository: SubagentRunRepository,
    private val subagentExecutionService: SubagentExecutionService,
    private val knowledgeRepository: LocalDeviceKnowledgeRepository,
    private val blobStore: BlobStore,
    private val runtimeClient: com.droidance.runtime.RuntimeProcessClient,
    @ApplicationContext private val context: Context
) : ViewModel() {
    val threadId: String = checkNotNull(savedStateHandle["threadId"])
    val turnId: String = checkNotNull(savedStateHandle["turnId"])

    private val _state = MutableStateFlow(TaskCockpitUiState())
    val state: StateFlow<TaskCockpitUiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 6)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            combine(history.thread(threadId), agentRuntime.taskTiming) { snapshot, timing ->
                snapshot to timing
            }.collect { (snapshot, timing) ->
                val thread = when (val projection = snapshot.value) {
                    is AgentThreadProjectionResult.Projected -> projection.thread
                    is AgentThreadProjectionResult.Quarantined -> null
                    null -> null
                }
                val segments = thread?.segmentPresentations(timing)
                    ?.filter { it.turnId == turnId }
                    .orEmpty()
                val goal = thread?.conversation?.entries
                    ?.filter {
                        it.turnId == turnId &&
                            it.kind in setOf(ConversationEntryKind.USER_MESSAGE, ConversationEntryKind.USER_STEER)
                    }
                    ?.joinToString("\n") { it.text.trim() }
                    ?.trim()
                    .orEmpty()
                _state.update {
                    it.copy(
                        loading = false,
                        historyUnavailable = snapshot.status == HistoryLoadStatus.UNAVAILABLE,
                        goal = goal,
                        segments = segments,
                        presentation = segments.lastOrNull()
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                agentRuntime.state,
                agentRuntime.currentConversationId,
                agentRuntime.taskTiming,
                agentRuntime.isPaused,
                agentRuntime.currentAction
            ) { runtimeState, currentConversation, timing, paused, action ->
                RuntimeSnapshot(runtimeState, currentConversation, timing?.turnId, paused, action)
            }.collect { snapshot ->
                val active = snapshot.state != AgentState.IDLE &&
                    snapshot.conversationId == threadId &&
                    snapshot.turnId == turnId
                _state.update {
                    it.copy(
                        active = active,
                        paused = active && snapshot.paused,
                        currentAction = snapshot.action.takeIf { active }.orEmpty(),
                        pendingInteraction = it.pendingInteraction?.takeIf { pending ->
                            active && pending.state == UserInteractionState.PENDING
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            agentRuntime.userInteractionRequest.collect { request ->
                _state.update { current ->
                    current.copy(
                        pendingInteraction = request?.takeIf {
                            it.turnId == turnId &&
                                it.state == UserInteractionState.PENDING &&
                                (it.kind == UserInteractionKind.HIGH_RISK_CONFIRMATION ||
                                    it.kind == UserInteractionKind.PERMISSION)
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                virtualSpaceManager.retainedExecution,
                virtualSpaceManager.retainedDisplayHasContent
            ) { retained, hasContent ->
                retained?.threadId == threadId && hasContent
            }.collect { canOpen ->
                _state.update { it.copy(canOpenVirtualSpace = canOpen) }
            }
        }
        viewModelScope.launch {
            combine(subagentRunRepository.state, knowledgeRepository.state) { runs, knowledge ->
                val retrieval = knowledge.retrievals.lastOrNull {
                    it.threadId == threadId && it.turnId == turnId
                }
                val recordsById = knowledge.records.associateBy { it.id }
                runs.runs.filter { it.threadId == threadId && it.turnId == turnId } to
                    retrieval?.hitIds.orEmpty().mapNotNull(recordsById::get)
            }.collect { (runs, knowledge) ->
                _state.update {
                    it.copy(subagentRuns = runs, usedKnowledge = knowledge)
                }
            }
        }
    }

    fun togglePause() {
        if (!_state.value.active) return
        agentRuntime.togglePause()
    }

    fun stopTask() {
        if (!_state.value.active) return
        conversationTasks.stop(threadId, origin = "task_cockpit_stop")
    }

    fun steer(text: String) {
        val command = text.trim()
        if (command.isEmpty() || !_state.value.active) return
        viewModelScope.launch {
            val accepted = agentRuntime.steerConversationInput(
                threadId,
                turnId,
                TurnRequest.create(
                    source = MessageSource.DIRECT,
                    rawText = command,
                    conversationId = threadId
                )
            )
            if (!accepted) {
                _messages.tryEmit(
                    ContextCompat.getContextForLanguage(context).getString(R.string.task_cockpit_steer_failed)
                )
            }
        }
    }

    fun recoverTask(mode: com.droidance.core.agent.TaskRecoveryMode) {
        if (_state.value.active) return
        viewModelScope.launch {
            try {
                val request = runtimeClient.prepareContinuation(threadId, turnId, mode)
                if (request == null) {
                    _messages.tryEmit(
                        ContextCompat.getContextForLanguage(context)
                            .getString(R.string.execution_continue_unavailable)
                    )
                    return@launch
                }
                conversationTasks.dispatch(
                    conversationId = threadId,
                    request = request,
                    mode = com.droidance.agent.ConversationSubmissionMode.QUEUE
                ) { prepared ->
                    conversationTasks.submit(
                        conversationId = threadId,
                        request = prepared,
                        onStream = {},
                        onCompleted = {},
                        onFailure = { error ->
                            _messages.tryEmit(error.message?.take(180) ?: error.javaClass.simpleName)
                        },
                        onFinished = {}
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _messages.tryEmit(error.message?.take(180) ?: error.javaClass.simpleName)
            }
        }
    }

    fun respondToApproval(requestId: String, decision: ToolApprovalDecision) {
        agentRuntime.respondToHighRiskConfirmation(requestId, decision)
    }

    fun cancelSubagentRun(runId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { subagentRunRepository.cancel(runId) }
        }
    }

    fun retrySubagentRun(run: SubagentRunRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                subagentExecutionService.retry(run)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _messages.tryEmit(error.message?.take(180) ?: error.javaClass.simpleName)
            }
        }
    }

    fun openVirtualSpace() {
        viewModelScope.launch(Dispatchers.IO) {
            val owner = virtualSpaceManager.retainedExecution.value
                ?.takeIf { it.threadId == threadId }
                ?: return@launch
            if (!virtualSpaceViewerLauncher.open(owner)) {
                _messages.tryEmit(
                    ContextCompat.getContextForLanguage(context).getString(
                        R.string.virtual_space_viewer_open_failed
                    )
                )
            }
        }
    }

    suspend fun loadAttachment(attachment: DetailAttachmentReadModel): ByteArray? =
        withContext(Dispatchers.IO) {
            if (attachment.sizeBytes !in 1..(8L * 1024L * 1024L)) return@withContext null
            runCatching { blobStore.read(attachment.contentRef, attachment.sizeBytes) }.getOrNull()
        }

    private data class RuntimeSnapshot(
        val state: AgentState,
        val conversationId: String?,
        val turnId: String?,
        val paused: Boolean,
        val action: String
    )
}
