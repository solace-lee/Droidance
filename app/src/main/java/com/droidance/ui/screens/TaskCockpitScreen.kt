// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidance.R
import com.droidance.core.agent.UserInteractionKind
import com.droidance.core.agent.UserInteractionRequest
import com.droidance.core.agent.UserInteractionState
import com.droidance.core.agent.orchestration.SubagentRole
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.core.agent.orchestration.SubagentRunStatus
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.core.agent.safety.ToolApprovalScope
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.ui.components.FlatMarkdown
import com.droidance.ui.components.droidanceCardBorder
import com.droidance.ui.execution.ExecutionProcessHistory
import com.droidance.ui.execution.EventStoreExecutionTimelinePresenter
import com.droidance.ui.execution.TaskPlanStepStatus
import com.droidance.ui.execution.TaskPlanStepUiState
import com.droidance.ui.execution.TurnPresentationUiState
import com.droidance.ui.icons.DroidanceIcons
import com.droidance.ui.screens.home.toolCapabilityName
import com.droidance.ui.screens.home.toolCapabilityReason
import com.droidance.ui.theme.AppShapes
import com.droidance.ui.theme.StatusSuccess
import com.droidance.ui.viewmodel.TaskCockpitTab
import com.droidance.ui.viewmodel.TaskCockpitUiState
import com.droidance.ui.viewmodel.TaskCockpitViewModel
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskCockpitScreen(
    onNavigateBack: () -> Unit,
    onOpenConversation: (String, String) -> Unit,
    viewModel: TaskCockpitViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(TaskCockpitTab.OVERVIEW) }

    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { snackbar.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.task_cockpit_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(DroidanceIcons.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            TaskCockpitActionBar(state, viewModel)
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        if (state.loading) {
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                TaskCockpitHeader(state)
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(TaskCockpitTab.entries) { entry ->
                        FilterChip(
                            selected = entry == tab,
                            onClick = { tab = entry },
                            label = { Text(taskCockpitTabLabel(entry)) }
                        )
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        TaskCockpitTab.OVERVIEW -> CockpitOverviewTab(state, viewModel)
                        TaskCockpitTab.TOOLS -> CockpitToolsTab(state, viewModel)
                        TaskCockpitTab.APPROVALS -> CockpitApprovalsTab(
                            state = state,
                            onRespond = viewModel::respondToApproval,
                            onHandleInChat = { onOpenConversation(viewModel.threadId, viewModel.turnId) }
                        )
                        TaskCockpitTab.SUBAGENTS -> CockpitSubagentsTab(state, viewModel)
                        TaskCockpitTab.KNOWLEDGE -> CockpitKnowledgeTab(state)
                    }
                }
            }
        }
    }
}

@Composable
private fun taskCockpitTabLabel(tab: TaskCockpitTab): String = stringResource(
    when (tab) {
        TaskCockpitTab.OVERVIEW -> R.string.task_cockpit_tab_overview
        TaskCockpitTab.TOOLS -> R.string.task_cockpit_tab_tools
        TaskCockpitTab.APPROVALS -> R.string.task_cockpit_tab_approvals
        TaskCockpitTab.SUBAGENTS -> R.string.task_cockpit_tab_subagents
        TaskCockpitTab.KNOWLEDGE -> R.string.task_cockpit_tab_knowledge
    }
)

@Composable
private fun TaskCockpitHeader(state: TaskCockpitUiState) {
    val presentation = state.presentation
    val pending = state.pendingInteraction
    val status = cockpitStatus(state)
    val waitingReason = when {
        pending?.kind == UserInteractionKind.PERMISSION -> pending.reason
        pending?.kind == UserInteractionKind.HIGH_RISK_CONFIRMATION ->
            pending.actionSummary ?: pending.toolName.orEmpty()
        state.paused -> presentation?.handoffReason().orEmpty().ifBlank { state.currentAction }
        else -> ""
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.task_cockpit_goal),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = CircleShape,
                    color = status.color.copy(alpha = 0.14f),
                    contentColor = status.color
                ) {
                    Text(
                        status.label,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Text(
                state.goal.ifBlank { state.presentation?.displayOpening.orEmpty().ifBlank { "—" } },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            if (waitingReason.isNotBlank()) {
                Text(
                    stringResource(R.string.task_cockpit_waiting_reason, waitingReason),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (state.active && state.currentAction.isNotBlank()) {
                Text(
                    stringResource(R.string.task_cockpit_current_action, state.currentAction),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.historyUnavailable) {
                Text(
                    stringResource(R.string.task_cockpit_history_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private data class CockpitStatus(val label: String, val color: Color)

@Composable
private fun cockpitStatus(state: TaskCockpitUiState): CockpitStatus {
    val presentation = state.presentation
    val pending = state.pendingInteraction
    return when {
        presentation?.isTerminal == true -> when (presentation.terminalStatus) {
            "done" -> CockpitStatus(
                stringResource(R.string.task_cockpit_status_done),
                StatusSuccess
            )
            "error", "failed", "interrupted" -> CockpitStatus(
                stringResource(R.string.task_cockpit_status_failed),
                MaterialTheme.colorScheme.error
            )
            else -> CockpitStatus(
                stringResource(R.string.task_cockpit_status_stopped),
                MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        pending != null || state.paused -> CockpitStatus(
            stringResource(
                if (pending != null) R.string.task_cockpit_status_waiting
                else R.string.task_cockpit_status_paused
            ),
            MaterialTheme.colorScheme.primary
        )
        state.active -> CockpitStatus(
            stringResource(R.string.task_cockpit_status_running),
            MaterialTheme.colorScheme.primary
        )
        else -> CockpitStatus(
            stringResource(R.string.task_cockpit_status_stopped),
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskCockpitActionBar(
    state: TaskCockpitUiState,
    viewModel: TaskCockpitViewModel
) {
    val presentation = state.presentation
    val recoverable = !state.active && presentation?.isTerminal == true &&
        presentation.terminalStatus in setOf("interrupted", "cancelled", "need_more_info", "error", "failed")
    if (!state.active && !state.canOpenVirtualSpace && !recoverable) return
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.canOpenVirtualSpace) {
                OutlinedButton(onClick = viewModel::openVirtualSpace) {
                    Text(stringResource(R.string.task_cockpit_open_device))
                }
            }
            if (state.active) {
                OutlinedButton(onClick = viewModel::togglePause) {
                    Text(
                        stringResource(
                            if (state.paused) R.string.task_cockpit_action_resume
                            else R.string.task_cockpit_action_pause
                        )
                    )
                }
                Button(
                    onClick = viewModel::stopTask,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.task_cockpit_action_stop))
                }
            }
            if (recoverable) {
                OutlinedButton(onClick = {
                    viewModel.recoverTask(com.droidance.core.agent.TaskRecoveryMode.CONTINUE)
                }) {
                    Text(stringResource(R.string.execution_recovery_continue))
                }
                OutlinedButton(onClick = {
                    viewModel.recoverTask(com.droidance.core.agent.TaskRecoveryMode.RETRY_FAILED)
                }) {
                    Text(stringResource(R.string.execution_recovery_retry_failed))
                }
                TextButton(onClick = {
                    viewModel.recoverTask(com.droidance.core.agent.TaskRecoveryMode.SKIP_FAILED)
                }) {
                    Text(stringResource(R.string.execution_recovery_skip_failed))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CockpitOverviewTab(
    state: TaskCockpitUiState,
    viewModel: TaskCockpitViewModel
) {
    val presentation = state.presentation
    val plan = presentation?.planSteps.orEmpty()
    var steerText by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (state.active) {
            item {
                Surface(
                    shape = AppShapes.Small,
                    color = MaterialTheme.colorScheme.surface,
                    border = droidanceCardBorder()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = steerText,
                            onValueChange = { steerText = it.take(2_000) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            placeholder = { Text(stringResource(R.string.task_cockpit_steer_hint)) }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(
                                onClick = {
                                    val message = steerText.trim()
                                    if (message.isNotEmpty()) {
                                        steerText = ""
                                        viewModel.steer(message)
                                    }
                                },
                                enabled = steerText.isNotBlank()
                            ) {
                                Text(stringResource(R.string.task_cockpit_steer_send))
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.task_cockpit_plan),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (plan.isNotEmpty()) {
                    Text(
                        "${stringResource(R.string.task_cockpit_completed_steps, plan.count { it.status == TaskPlanStepStatus.DONE })} · " +
                            stringResource(
                                R.string.task_cockpit_pending_steps,
                                plan.count { it.status != TaskPlanStepStatus.DONE }
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (plan.isEmpty()) {
            item {
                CockpitEmpty(stringResource(R.string.task_cockpit_no_plan))
            }
        } else {
            items(plan) { step ->
                CockpitPlanStepRow(step)
            }
        }
        val opening = presentation?.displayOpening?.trim().orEmpty()
        if (opening.isNotBlank()) {
            item {
                CockpitTextSection(stringResource(R.string.task_cockpit_summary), opening)
            }
        }
        presentation?.reportedResults?.forEach { reported ->
            item {
                CockpitTextSection(stringResource(R.string.task_cockpit_report), reported.text)
            }
        }
        val finalSummary = presentation?.finalSummary?.trim().orEmpty()
        if (finalSummary.isNotBlank()) {
            item {
                CockpitTextSection(stringResource(R.string.task_cockpit_summary), finalSummary)
            }
        }
    }
}

@Composable
private fun CockpitPlanStepRow(step: TaskPlanStepUiState) {
    val label = stringResource(
        when (step.status) {
            TaskPlanStepStatus.PENDING -> R.string.task_cockpit_step_pending
            TaskPlanStepStatus.IN_PROGRESS -> R.string.task_cockpit_step_in_progress
            TaskPlanStepStatus.DONE -> R.string.task_cockpit_step_done
            TaskPlanStepStatus.FAILED -> R.string.task_cockpit_step_failed
        }
    )
    val color = when (step.status) {
        TaskPlanStepStatus.DONE -> StatusSuccess
        TaskPlanStepStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
        TaskPlanStepStatus.FAILED -> MaterialTheme.colorScheme.error
        TaskPlanStepStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(8.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.size(8.dp),
                    shape = CircleShape,
                    color = color
                ) {}
            }
            Text(
                step.title,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = color
            )
        }
    }
}

@Composable
private fun CockpitTextSection(title: String, text: String) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlatMarkdown(text, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CockpitToolsTab(
    state: TaskCockpitUiState,
    viewModel: TaskCockpitViewModel
) {
    val presentation = state.presentation ?: return CockpitEmpty(
        stringResource(R.string.task_cockpit_no_tools)
    )
    val progress = presentation.progressHistory(state.active, state.paused)
    val hasHistory = remember(presentation, progress) {
        EventStoreExecutionTimelinePresenter.hasHistory(
            presentation.activity,
            progress,
            presentation.handoffHistory
        )
    }
    if (!hasHistory) {
        CockpitEmpty(stringResource(R.string.task_cockpit_no_tools))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item {
            ExecutionProcessHistory(
                activity = presentation.activity,
                progressHistory = progress,
                toolDetails = presentation.toolDetails,
                handoffHistory = presentation.handoffHistory,
                loadAttachment = viewModel::loadAttachment,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CockpitApprovalsTab(
    state: TaskCockpitUiState,
    onRespond: (String, ToolApprovalDecision) -> Unit,
    onHandleInChat: () -> Unit
) {
    val pending = state.pendingInteraction
    if (pending == null) {
        CockpitEmpty(stringResource(R.string.task_cockpit_no_approvals))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp)
    ) {
        item {
            CockpitApprovalCard(pending, onRespond, onHandleInChat)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CockpitApprovalCard(
    request: UserInteractionRequest,
    onRespond: (String, ToolApprovalDecision) -> Unit,
    onHandleInChat: () -> Unit
) {
    val capability = request.capability
    val title = if (capability != null) toolCapabilityName(capability)
    else request.toolName.orEmpty()
    val reason = if (capability != null) toolCapabilityReason(capability)
    else request.reason
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            request.actionSummary?.takeIf(String::isNotBlank)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(reason, style = MaterialTheme.typography.bodySmall)
            if (request.kind == UserInteractionKind.HIGH_RISK_CONFIRMATION) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = {
                        onRespond(request.requestId, ToolApprovalDecision.DENY)
                    }) {
                        Text(stringResource(R.string.tool_confirmation_deny))
                    }
                    Button(onClick = {
                        onRespond(request.requestId, ToolApprovalDecision.ALLOW_ONCE)
                    }) {
                        Text(stringResource(R.string.tool_confirmation_allow_once))
                    }
                    if (request.approvalScope == ToolApprovalScope.TASK && !request.irreversible) {
                        TextButton(onClick = {
                            onRespond(request.requestId, ToolApprovalDecision.ALLOW_FOR_TASK)
                        }) {
                            Text(stringResource(R.string.tool_confirmation_allow_task))
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onHandleInChat) {
                        Text(stringResource(R.string.task_cockpit_handle_in_chat))
                    }
                }
            }
        }
    }
}

@Composable
private fun CockpitSubagentsTab(
    state: TaskCockpitUiState,
    viewModel: TaskCockpitViewModel
) {
    if (state.subagentRuns.isEmpty()) {
        CockpitEmpty(stringResource(R.string.task_cockpit_no_subagents))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(state.subagentRuns, key = { it.id }) { run ->
            CockpitSubagentCard(
                run = run,
                onCancel = { viewModel.cancelSubagentRun(run.id) },
                onRetry = { viewModel.retrySubagentRun(run) }
            )
        }
    }
}

@Composable
private fun CockpitSubagentCard(
    run: SubagentRunRecord,
    onCancel: () -> Unit,
    onRetry: () -> Unit
) {
    var expanded by remember(run.id) { mutableStateOf(false) }
    val statusLabel = stringResource(
        when (run.status) {
            SubagentRunStatus.RUNNING -> R.string.workbench_subagents_status_running
            SubagentRunStatus.SUCCEEDED -> R.string.workbench_subagents_status_succeeded
            SubagentRunStatus.FAILED -> R.string.workbench_subagents_status_failed
            SubagentRunStatus.CANCELED -> R.string.workbench_subagents_status_canceled
            SubagentRunStatus.BUDGET_EXHAUSTED -> R.string.workbench_subagents_status_budget
        }
    )
    val statusColor = when (run.status) {
        SubagentRunStatus.RUNNING -> MaterialTheme.colorScheme.primary
        SubagentRunStatus.SUCCEEDED -> StatusSuccess
        SubagentRunStatus.FAILED, SubagentRunStatus.BUDGET_EXHAUSTED -> MaterialTheme.colorScheme.error
        SubagentRunStatus.CANCELED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val roleLabel = stringResource(
        when (run.role) {
            SubagentRole.RESEARCHER -> R.string.workbench_subagents_role_researcher
            SubagentRole.PLANNER -> R.string.workbench_subagents_role_planner
            SubagentRole.REVIEWER -> R.string.workbench_subagents_role_reviewer
            SubagentRole.CRITIC -> R.string.workbench_subagents_role_critic
            SubagentRole.CODER -> R.string.workbench_subagents_role_coder
        }
    )
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    roleLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = CircleShape,
                    color = statusColor.copy(alpha = 0.14f),
                    contentColor = statusColor
                ) {
                    Text(
                        statusLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Text(
                run.task,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            val duration = run.completedAtMs?.let { it - run.startedAtMs }
            if (duration != null) {
                Text(
                    stringResource(
                        R.string.workbench_subagents_duration,
                        String.format(Locale.getDefault(), "%.1fs", duration / 1000.0)
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (run.status == SubagentRunStatus.RUNNING) {
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.workbench_subagents_cancel))
                    }
                } else {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.workbench_subagents_retry))
                    }
                }
                if (run.content != null || run.error != null) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(stringResource(if (expanded) R.string.common_hide else R.string.common_show))
                    }
                }
            }
            if (expanded) {
                SelectionContainer {
                    Text(
                        run.content ?: run.error.orEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (run.content == null && run.error != null) {
                            MaterialTheme.colorScheme.error
                        } else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun CockpitKnowledgeTab(state: TaskCockpitUiState) {
    if (state.usedKnowledge.isEmpty()) {
        CockpitEmpty(stringResource(R.string.task_cockpit_no_knowledge))
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(state.usedKnowledge, key = { it.id }) { record ->
            CockpitKnowledgeCard(record)
        }
    }
}

@Composable
private fun CockpitKnowledgeCard(record: DeviceKnowledgeRecord) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    record.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(
                        when (record.status) {
                            com.droidance.core.knowledge.device.DeviceKnowledgeStatus.CANDIDATE ->
                                R.string.workbench_knowledge_status_candidate
                            com.droidance.core.knowledge.device.DeviceKnowledgeStatus.VERIFIED ->
                                R.string.workbench_knowledge_status_verified
                            com.droidance.core.knowledge.device.DeviceKnowledgeStatus.STALE ->
                                R.string.workbench_knowledge_status_stale
                            com.droidance.core.knowledge.device.DeviceKnowledgeStatus.ARCHIVED ->
                                R.string.workbench_knowledge_status_archived
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                record.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CockpitEmpty(text: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
