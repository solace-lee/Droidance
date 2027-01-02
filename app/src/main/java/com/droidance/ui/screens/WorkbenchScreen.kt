// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import com.droidance.R
import com.droidance.core.agent.UserInteractionKind
import com.droidance.core.agent.UserInteractionRequest
import com.droidance.core.agent.coding.CodingDiffResult
import com.droidance.core.agent.coding.CodingDiffStatus
import com.droidance.core.agent.coding.CodingRevision
import com.droidance.core.agent.config.ToolCapabilityRule
import com.droidance.core.agent.evaluation.EvaluationCaseDefinition
import com.droidance.core.agent.evaluation.EvaluationComparison
import com.droidance.core.agent.evaluation.EvaluationRegressionKind
import com.droidance.core.agent.evaluation.EvaluationRegressionKind.IMPROVED
import com.droidance.core.agent.evaluation.EvaluationRegressionKind.NEW_BASELINE
import com.droidance.core.agent.evaluation.EvaluationRegressionKind.REGRESSED
import com.droidance.core.agent.evaluation.EvaluationRegressionKind.UNCHANGED
import com.droidance.core.agent.evaluation.RUNTIME_HEALTH_CASE_ID
import com.droidance.core.agent.evaluation.TaskEvaluationResult
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.core.agent.safety.ToolApprovalScope
import com.droidance.core.agent.orchestration.SubagentRole
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.core.agent.orchestration.SubagentRunStatus
import com.droidance.core.agent.orchestration.SubagentRunTrigger
import com.droidance.core.knowledge.device.DeviceKnowledgeKind
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.core.knowledge.device.DeviceKnowledgeStatus
import com.droidance.orchestration.mcp.McpConnectionState
import com.droidance.orchestration.mcp.McpServerRecord
import com.droidance.orchestration.mcp.McpToolRecord
import com.droidance.orchestration.mcp.McpToolApprovalMode
import com.droidance.orchestration.mcp.McpTestSchema
import com.droidance.orchestration.mcp.parseMcpTestSchema
import com.droidance.orchestration.mcp.buildMcpTestArguments
import com.droidance.privacy.AppPrivacyMode
import com.droidance.privacy.AppPrivacyPolicy
import com.droidance.remote.RemoteTaskProtocol
import com.droidance.remote.RemoteWorkerConfig
import com.droidance.automation.NotificationInfo
import com.droidance.notifications.NotificationDigestError
import com.droidance.notifications.NotificationDigestUiState
import com.droidance.notifications.NotificationDigestViewModel
import com.droidance.notifications.NotificationAlertSettings
import com.droidance.notifications.NotificationAlertSettingsStore
import com.droidance.notifications.formatMinutesOfDay
import com.droidance.config.ModelCostSummary
import com.droidance.config.ModelFallbackChain
import com.droidance.config.ModelPerformanceRow
import com.droidance.ui.components.DroidanceDialog
import com.droidance.ui.components.droidanceCardBorder
import com.droidance.ui.components.droidanceFieldColors
import com.droidance.ui.icons.DroidanceIcons
import com.droidance.ui.screens.home.toolCapabilityName
import com.droidance.ui.screens.home.toolCapabilityReason
import com.droidance.ui.theme.AppShapes
import com.droidance.ui.theme.StatusSuccess
import com.droidance.ui.viewmodel.CodeWorkbenchState
import com.droidance.ui.viewmodel.WorkbenchNotice
import com.droidance.ui.viewmodel.WorkbenchNoticeKind
import com.droidance.ui.viewmodel.WorkbenchTab
import com.droidance.ui.viewmodel.WorkbenchUiState
import com.droidance.ui.viewmodel.WorkbenchViewModel
import com.droidance.ui.viewmodel.McpToolTestState
import com.droidance.voicecontacts.VoiceContactImportMode
import com.droidance.voicecontacts.VoiceContactImportPreview
import com.droidance.voicecontacts.VoiceContactSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkbenchScreen(
    onNavigateBack: () -> Unit,
    onOpenConversation: (String, String?) -> Unit = { _, _ -> },
    initialTab: WorkbenchTab? = null,
    onInitialTabApplied: () -> Unit = {},
    viewModel: WorkbenchViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val taskDashboard by viewModel.taskDashboard.collectAsStateWithLifecycle()
    val modelCost by viewModel.modelCost.collectAsStateWithLifecycle()
    LaunchedEffect(initialTab) {
        if (initialTab != null) {
            viewModel.selectTab(initialTab)
            onInitialTabApplied()
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var confirmRefresh by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.notices.collectLatest { notice ->
            snackbar.showSnackbar(workbenchNoticeText(context, notice))
        }
    }

    if (confirmRefresh) {
        val selected = state.code.selectedPath.orEmpty()
        DroidanceDialog(
            onDismissRequest = { confirmRefresh = false },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_body, selected),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_action),
            destructive = true,
            onConfirm = {
                confirmRefresh = false
                viewModel.refresh()
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { confirmRefresh = false }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            DroidanceIcons.ArrowBack,
                            contentDescription = androidx.compose.ui.res.stringResource(R.string.common_back)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (state.code.isDirty) confirmRefresh = true else viewModel.refresh()
                        },
                        enabled = !state.loading
                    ) {
                        Icon(
                            DroidanceIcons.Refresh,
                            contentDescription = androidx.compose.ui.res.stringResource(R.string.workbench_refresh)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding)
        ) {
            WorkbenchTabs(
                selected = state.tab,
                onSelect = viewModel::selectTab
            )
            if (state.loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.size(12.dp))
                        Text(
                            androidx.compose.ui.res.stringResource(R.string.workbench_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                when (state.tab) {
                    WorkbenchTab.TASKS -> TaskWorkbenchTab(taskDashboard, onOpenConversation)
                    WorkbenchTab.NOTIFICATIONS -> NotificationDigestWorkbenchTab()
                    WorkbenchTab.CODE -> CodeWorkbenchTab(state.code, viewModel)
                    WorkbenchTab.KNOWLEDGE -> KnowledgeWorkbenchTab(state, viewModel, onOpenConversation)
                    WorkbenchTab.EVALUATION -> EvaluationWorkbenchTab(state, viewModel)
                    WorkbenchTab.MODELS -> ModelWorkbenchTab(modelCost)
                    WorkbenchTab.APPROVALS -> ApprovalWorkbenchTab(state, viewModel, onOpenConversation)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkbenchTabs(
    selected: WorkbenchTab,
    onSelect: (WorkbenchTab) -> Unit
) {
    val labels = listOf(
        R.string.workbench_tab_tasks,
        R.string.workbench_tab_notifications,
        R.string.workbench_tab_code,
        R.string.workbench_tab_knowledge,
        R.string.workbench_tab_eval,
        R.string.workbench_tab_models,
        R.string.workbench_tab_approvals
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        WorkbenchTab.entries.forEachIndexed { index, tab ->
            FilterChip(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                label = {
                    Text(
                    androidx.compose.ui.res.stringResource(labels[index]),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

private enum class TaskDashboardFilter {
    ALL,
    ACTIVE,
    ATTENTION,
    COMPLETED
}

@Composable
private fun TaskWorkbenchTab(
    dashboard: com.droidance.ui.viewmodel.TaskDashboardState,
    onOpenConversation: (String, String?) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(TaskDashboardFilter.ALL) }
    val filtered = remember(dashboard.tasks, query, filter) {
        val needle = query.trim().lowercase()
        dashboard.tasks.filter { task ->
            val matchesFilter = when (filter) {
                TaskDashboardFilter.ALL -> true
                TaskDashboardFilter.ACTIVE -> task.status == com.droidance.ui.viewmodel.TaskDashboardStatus.RUNNING
                TaskDashboardFilter.ATTENTION -> task.status in setOf(
                    com.droidance.ui.viewmodel.TaskDashboardStatus.WAITING_USER,
                    com.droidance.ui.viewmodel.TaskDashboardStatus.FAILED,
                    com.droidance.ui.viewmodel.TaskDashboardStatus.INTERRUPTED
                )
                TaskDashboardFilter.COMPLETED -> task.status == com.droidance.ui.viewmodel.TaskDashboardStatus.DONE
            }
            matchesFilter && (
                needle.isBlank() || task.title.lowercase().contains(needle) ||
                    task.summary.lowercase().contains(needle) || task.threadId.contains(needle, true)
                )
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (dashboard.pendingApprovalThreadId != null) {
            item(key = "pending-approval") {
                Surface(
                    shape = AppShapes.Card,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                androidx.compose.ui.res.stringResource(R.string.workbench_task_attention_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                dashboard.pendingApprovalReason?.take(180)
                                    ?: androidx.compose.ui.res.stringResource(R.string.workbench_task_attention_detail),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = {
                            onOpenConversation(
                                requireNotNull(dashboard.pendingApprovalThreadId),
                                dashboard.pendingApprovalTurnId
                            )
                        }) {
                            Text(androidx.compose.ui.res.stringResource(R.string.workbench_task_open))
                        }
                    }
                }
            }
        }
        item(key = "dashboard-summary") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DashboardMetric(
                    androidx.compose.ui.res.stringResource(R.string.workbench_task_metric_total),
                    dashboard.tasks.size.toString(),
                    Modifier.weight(1f)
                )
                DashboardMetric(
                    androidx.compose.ui.res.stringResource(R.string.workbench_task_metric_active),
                    dashboard.activeCount.toString(),
                    Modifier.weight(1f)
                )
                DashboardMetric(
                    androidx.compose.ui.res.stringResource(R.string.workbench_task_metric_tokens),
                    compactCount(dashboard.totalTokens),
                    Modifier.weight(1f)
                )
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_task_search)) },
                shape = AppShapes.Control,
                colors = droidanceFieldColors()
            )
        }
        item {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TaskDashboardFilter.entries.forEach { value ->
                    FilterChip(
                        selected = filter == value,
                        onClick = { filter = value },
                        label = {
                            Text(androidx.compose.ui.res.stringResource(when (value) {
                                TaskDashboardFilter.ALL -> R.string.workbench_task_filter_all
                                TaskDashboardFilter.ACTIVE -> R.string.workbench_task_filter_active
                                TaskDashboardFilter.ATTENTION -> R.string.workbench_task_filter_attention
                                TaskDashboardFilter.COMPLETED -> R.string.workbench_task_filter_done
                            }))
                        }
                    )
                }
            }
        }
        if (filtered.isEmpty()) {
            item {
                EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_task_empty))
            }
        } else {
            items(filtered, key = { it.threadId }) { task ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(
                        enabled = task.turnId != null,
                        onClick = { task.turnId?.let { onOpenConversation(task.threadId, it) } }
                    ),
                    shape = AppShapes.Card,
                    color = MaterialTheme.colorScheme.surface,
                    border = droidanceCardBorder()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                task.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TaskStatusPill(task.status)
                        }
                        if (task.summary.isNotBlank()) Text(
                            task.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            listOf(
                                "⏱ ${compactDuration(task.durationMs)}",
                                "◈ ${compactCount(task.tokens.totalTokens)}",
                                "▣ ${task.artifactCount}"
                            ).joinToString("  ·  "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun TaskStatusPill(status: com.droidance.ui.viewmodel.TaskDashboardStatus) {
    val (label, color) = when (status) {
        com.droidance.ui.viewmodel.TaskDashboardStatus.RUNNING ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_running) to MaterialTheme.colorScheme.primary
        com.droidance.ui.viewmodel.TaskDashboardStatus.WAITING_USER ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_waiting) to Color(0xFFD18B24)
        com.droidance.ui.viewmodel.TaskDashboardStatus.FAILED ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_failed) to MaterialTheme.colorScheme.error
        com.droidance.ui.viewmodel.TaskDashboardStatus.INTERRUPTED ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_stopped) to Color(0xFFD18B24)
        com.droidance.ui.viewmodel.TaskDashboardStatus.DONE ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_done) to com.droidance.ui.theme.StatusSuccess
        com.droidance.ui.viewmodel.TaskDashboardStatus.IDLE ->
            androidx.compose.ui.res.stringResource(R.string.workbench_task_status_idle) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = androidx.compose.foundation.shape.CircleShape, color = color.copy(alpha = 0.14f), contentColor = color) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private fun compactCount(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}

private fun compactDuration(ms: Long): String = when {
    ms <= 0L -> "—"
    ms < 1_000L -> "${ms}ms"
    ms < 60_000L -> String.format(Locale.US, "%.1fs", ms / 1_000.0)
    else -> "${ms / 60_000L}m"
}

@Composable
private fun NotificationDigestWorkbenchTab(
    viewModel: NotificationDigestViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingSendKey by remember { mutableStateOf<String?>(null) }
    var alertSettings by remember { mutableStateOf(NotificationAlertSettingsStore.read(context)) }
    var alertExpanded by remember { mutableStateOf(false) }
    var importantText by remember {
        mutableStateOf(alertSettings.importantContacts.joinToString(", "))
    }
    fun updateAlertSettings(updated: NotificationAlertSettings) {
        alertSettings = updated
        NotificationAlertSettingsStore.save(context, updated)
    }
    val accessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { viewModel.refresh() }
    LaunchedEffect(Unit) { viewModel.refresh() }

    fun openNotificationAccess() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        runCatching { accessLauncher.launch(intent) }.onFailure {
            runCatching {
                accessLauncher.launch(
                    android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                )
            }
        }
    }

    if (state.loading && state.items.isEmpty() && state.available) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                NotificationAlertSettingsCard(
                    settings = alertSettings,
                    expanded = alertExpanded,
                    onExpandedChange = { alertExpanded = it },
                    importantText = importantText,
                    onImportantTextChange = { value ->
                        importantText = value
                        updateAlertSettings(
                            alertSettings.copy(
                                importantContacts = value
                                    .split(',', '，', '\n')
                                    .map(String::trim)
                                    .filter(String::isNotBlank)
                                    .distinct()
                            )
                        )
                    },
                    onUpdate = ::updateAlertSettings,
                    onPickStart = {
                        android.app.TimePickerDialog(
                            context,
                            { _, hour, minute ->
                                updateAlertSettings(
                                    alertSettings.copy(quietStartMinutes = hour * 60 + minute)
                                )
                            },
                            alertSettings.quietStartMinutes / 60,
                            alertSettings.quietStartMinutes % 60,
                            true
                        ).show()
                    },
                    onPickEnd = {
                        android.app.TimePickerDialog(
                            context,
                            { _, hour, minute ->
                                updateAlertSettings(
                                    alertSettings.copy(quietEndMinutes = hour * 60 + minute)
                                )
                            },
                            alertSettings.quietEndMinutes / 60,
                            alertSettings.quietEndMinutes % 60,
                            true
                        ).show()
                    }
                )
            }
            if (!state.available) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = AppShapes.Card,
                        color = MaterialTheme.colorScheme.surface,
                        border = droidanceCardBorder()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    if (state.loadFailed) R.string.notification_digest_unavailable_title
                                    else R.string.notification_digest_access_title
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    if (state.loadFailed) R.string.notification_digest_unavailable_body
                                    else R.string.notification_digest_access_body
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = ::openNotificationAccess,
                                shape = AppShapes.Control
                            ) {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        R.string.notification_digest_grant_access
                                    )
                                )
                            }
                        }
                    }
                }
            } else {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.notification_digest_count,
                                state.items.size
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::refresh, enabled = !state.loading) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_refresh
                                )
                            )
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(
                            onClick = viewModel::selectAll,
                            enabled = state.items.isNotEmpty() && state.selectedKeys.size < state.items.size
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_select_all
                                )
                            )
                        }
                        TextButton(
                            onClick = viewModel::clearSelection,
                            enabled = state.selectedKeys.isNotEmpty()
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_clear_selection
                                )
                            )
                        }
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.notification_digest_selected,
                                state.selectedKeys.size,
                                state.items.size
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                item {
                    Button(
                        onClick = viewModel::summarizeSelected,
                        enabled = !state.summarizing && state.selectedKeys.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = AppShapes.Control
                    ) {
                        if (state.summarizing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_summarizing
                                )
                            )
                        } else {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_summarize,
                                    state.selectedKeys.size
                                )
                            )
                        }
                    }
                }
                state.summaryError?.let { error ->
                    item {
                        Text(
                            notificationDigestErrorText(error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (state.summary.isNotBlank()) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = AppShapes.Card,
                            color = MaterialTheme.colorScheme.surface,
                            border = droidanceCardBorder()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        androidx.compose.ui.res.stringResource(
                                            R.string.notification_digest_summary_title
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = viewModel::clearSummary) {
                                        Text(
                                            androidx.compose.ui.res.stringResource(
                                                R.string.notification_digest_clear_summary
                                            )
                                        )
                                    }
                                }
                                SelectionContainer {
                                    Text(
                                        state.summary,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.items.isEmpty()) {
                    item {
                        EmptyWorkbenchState(
                            androidx.compose.ui.res.stringResource(
                                R.string.notification_digest_empty
                            )
                        )
                    }
                } else {
                    items(state.items, key = { it.key }) { item ->
                        NotificationDigestCard(
                            item = item,
                            state = state,
                            viewModel = viewModel,
                            onConfirmSend = { pendingSendKey = it }
                        )
                    }
                }
            }
        }
    }

    pendingSendKey?.let { key ->
        val item = state.items.firstOrNull { it.key == key }
        val draft = state.replyDrafts[key].orEmpty()
        if (item != null) {
            DroidanceDialog(
                onDismissRequest = { pendingSendKey = null },
                title = androidx.compose.ui.res.stringResource(
                    R.string.notification_digest_send_dialog_title
                ),
                text = androidx.compose.ui.res.stringResource(
                    R.string.notification_digest_send_dialog_body,
                    item.appName,
                    item.title.ifBlank { item.appName },
                    draft
                ),
                confirmLabel = androidx.compose.ui.res.stringResource(
                    R.string.notification_digest_confirm_send
                ),
                onConfirm = {
                    pendingSendKey = null
                    viewModel.sendReply(key)
                },
                confirmEnabled = draft.isNotBlank() && state.replyBusyKey == null,
                dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
                onDismiss = { pendingSendKey = null }
            )
        }
    }
}

@Composable
private fun NotificationAlertSettingsCard(
    settings: NotificationAlertSettings,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    importantText: String,
    onImportantTextChange: (String) -> Unit,
    onUpdate: (NotificationAlertSettings) -> Unit,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onExpandedChange(!expanded) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.notification_alert_settings_title
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        androidx.compose.ui.res.stringResource(
                            if (settings.enabled) R.string.notification_alert_settings_status_on
                            else R.string.notification_alert_settings_status_off
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (settings.enabled) StatusSuccess
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onExpandedChange(!expanded) }) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            if (expanded) R.string.notification_alert_settings_done
                            else R.string.notification_alert_settings_edit
                        )
                    )
                }
            }
            if (expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_enable
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_enable_detail
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.enabled,
                            onCheckedChange = { onUpdate(settings.copy(enabled = it)) }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_quiet_toggle
                                ),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_quiet_detail
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.quietHoursEnabled,
                            onCheckedChange = {
                                onUpdate(settings.copy(quietHoursEnabled = it))
                            }
                        )
                    }
                    if (settings.quietHoursEnabled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPickStart,
                                modifier = Modifier.weight(1f),
                                shape = AppShapes.Control
                            ) {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        R.string.notification_alert_quiet_start
                                    ) + " " + formatMinutesOfDay(settings.quietStartMinutes)
                                )
                            }
                            OutlinedButton(
                                onClick = onPickEnd,
                                modifier = Modifier.weight(1f),
                                shape = AppShapes.Control
                            ) {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        R.string.notification_alert_quiet_end
                                    ) + " " + formatMinutesOfDay(settings.quietEndMinutes)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = importantText,
                        onValueChange = onImportantTextChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_important_label
                                )
                            )
                        },
                        supportingText = {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_alert_important_hint
                                )
                            )
                        },
                        minLines = 1,
                        maxLines = 3,
                        shape = AppShapes.Control,
                        colors = droidanceFieldColors()
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationDigestCard(
    item: NotificationInfo,
    state: NotificationDigestUiState,
    viewModel: NotificationDigestViewModel,
    onConfirmSend: (String) -> Unit
) {
    val selected = item.key in state.selectedKeys
    val sent = item.key in state.sentKeys
    val draft = state.replyDrafts[item.key]
    val editing = state.editingReplyKey == item.key
    val busy = state.replyBusyKey == item.key
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { viewModel.toggleSelected(item.key) }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title.ifBlank { item.appName },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${item.appName} · ${formatWorkbenchTime(item.timestamp)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (item.content.isNotBlank()) {
                Text(
                    item.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
            when {
                sent -> Text(
                    androidx.compose.ui.res.stringResource(R.string.notification_digest_sent),
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusSuccess,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                )
                editing -> {
                    OutlinedTextField(
                        value = draft.orEmpty(),
                        onValueChange = { viewModel.updateReplyDraft(item.key, it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_reply_label
                                )
                            )
                        },
                        minLines = 1,
                        maxLines = 4,
                        shape = AppShapes.Control,
                        colors = droidanceFieldColors()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { viewModel.discardReply(item.key) },
                            enabled = !busy
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_discard_reply
                                )
                            )
                        }
                        Button(
                            onClick = { onConfirmSend(item.key) },
                            enabled = !busy && !draft.isNullOrBlank(),
                            shape = AppShapes.Control
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    if (busy) R.string.notification_digest_sending
                                    else R.string.notification_digest_confirm_send
                                )
                            )
                        }
                    }
                }
                !draft.isNullOrBlank() -> {
                    Text(
                        draft,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { viewModel.beginReplyEdit(item.key) },
                            enabled = !busy
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_edit_reply
                                )
                            )
                        }
                        TextButton(
                            onClick = { viewModel.discardReply(item.key) },
                            enabled = !busy
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_discard_reply
                                )
                            )
                        }
                        Button(
                            onClick = { onConfirmSend(item.key) },
                            enabled = !busy,
                            shape = AppShapes.Control
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_confirm_send
                                )
                            )
                        }
                    }
                }
                else -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.canReply) {
                        TextButton(
                            onClick = { viewModel.draftReply(item.key) },
                            enabled = !busy && state.replyBusyKey == null
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        R.string.notification_digest_generating
                                    )
                                )
                            } else {
                                Text(
                                    androidx.compose.ui.res.stringResource(
                                        R.string.notification_digest_generate_reply
                                    )
                                )
                            }
                        }
                        TextButton(
                            onClick = { viewModel.beginReplyEdit(item.key) },
                            enabled = !busy
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_write_reply
                                )
                            )
                        }
                    } else {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.notification_digest_no_direct_reply
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(start = 4.dp)
                        )
                        TextButton(onClick = { viewModel.openNotification(item.key) }) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.notification_digest_open
                                )
                            )
                        }
                    }
                }
            }
            if (state.replyErrorFor == item.key && state.replyError != null) {
                Text(
                    notificationDigestErrorText(state.replyError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun notificationDigestErrorText(error: NotificationDigestError): String =
    androidx.compose.ui.res.stringResource(
        when (error) {
            NotificationDigestError.MODEL_UNAVAILABLE -> R.string.notification_digest_error_model
            NotificationDigestError.EMPTY_RESPONSE -> R.string.notification_digest_error_empty
            NotificationDigestError.REQUEST_FAILED -> R.string.notification_digest_error_request
            NotificationDigestError.NO_SELECTION -> R.string.notification_digest_error_selection
            NotificationDigestError.SEND_FAILED -> R.string.notification_digest_error_send
            NotificationDigestError.REPLY_UNSUPPORTED -> R.string.notification_digest_error_reply_unsupported
            NotificationDigestError.OPEN_FAILED -> R.string.notification_digest_error_open
        }
    )

private fun formatRate(rate: Double?): String =
    rate?.let { String.format(Locale.US, "%.1f%%", it * 100.0) } ?: "—"

@Composable
private fun ModelWorkbenchTab(summary: ModelCostSummary) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!summary.hasData) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_models_empty)
                )
            }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_calls),
                            compactCount(summary.totalCalls),
                            Modifier.weight(1f)
                        )
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_tokens),
                            compactCount(summary.totalTokens),
                            Modifier.weight(1f)
                        )
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_cache),
                            formatRate(summary.cacheHitRate),
                            Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_success),
                            formatRate(summary.successRate),
                            Modifier.weight(1f)
                        )
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_latency),
                            compactDuration(summary.averageLatencyMs ?: 0L),
                            Modifier.weight(1f)
                        )
                        DashboardMetric(
                            androidx.compose.ui.res.stringResource(R.string.workbench_models_metric_turns),
                            summary.totalTurns.toString(),
                            Modifier.weight(1f)
                        )
                    }
                }
            }
            if (summary.fallbackChains.isNotEmpty()) {
                item {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_models_fallback_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(summary.fallbackChains, key = { it.providerId }) { chain ->
                    ModelFallbackChainCard(chain)
                }
            }
            if (summary.models.isNotEmpty()) {
                item {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_models_rows_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(summary.models, key = { "${it.providerName}:${it.modelId}" }) { row ->
                    ModelPerformanceCard(row)
                }
            }
            item {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_models_usage_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun ModelFallbackChainCard(chain: ModelFallbackChain) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    chain.providerName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                StatusTextPill(
                    if (chain.downgraded) {
                        androidx.compose.ui.res.stringResource(R.string.workbench_models_downgraded)
                    } else {
                        androidx.compose.ui.res.stringResource(R.string.workbench_models_normal)
                    },
                    if (chain.downgraded) Color(0xFFD18B24) else StatusSuccess
                )
            }
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_models_current_model,
                    chain.currentModel
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_models_fallback_order,
                    chain.models.joinToString(" -> ")
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ModelPerformanceCard(row: ModelPerformanceRow) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        row.modelId,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (row.providerName.isNotBlank() && row.providerName != row.modelId) {
                        Text(
                            row.providerName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                row.successRate?.let { rate ->
                    StatusTextPill(formatRate(rate), if (rate >= 0.9) StatusSuccess else Color(0xFFD18B24))
                }
            }
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_models_row_usage,
                    compactCount(row.calls),
                    compactCount(row.totalTokens),
                    formatRate(row.cacheHitRate),
                    compactDuration(row.averageLatencyMs ?: 0L)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (row.turns > 0) {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.workbench_models_row_outcomes,
                        row.successes,
                        row.failures,
                        row.interrupted
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            row.failuresByReason.take(2).forEach { failure ->
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.workbench_models_failure_line,
                        modelFailureReasonText(failure.code),
                        failure.count
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun StatusTextPill(text: String, color: Color) {
    Surface(shape = CircleShape, color = color.copy(alpha = 0.14f), contentColor = color) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun modelFailureReasonText(code: String): String {
    val upper = code.uppercase(Locale.US)
    return when {
        listOf("401", "403", "AUTH", "API_KEY", "UNAUTHORIZED", "FORBIDDEN", "CREDENTIAL")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_auth)
        listOf("429", "RATE", "QUOTA", "LIMIT", "BALANCE").any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_rate_limit)
        upper.contains("TIMEOUT") || upper.contains("TIMED_OUT") ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_timeout)
        listOf("NETWORK", "CONNECTION", "DNS", "TLS", "SOCKET", "OFFLINE")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_network)
        listOf("HTTP_5", "SERVER", "UNAVAILABLE", "OVERLOAD", "SERVICE")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_server)
        listOf("MODEL", "PROTOCOL", "TRANSPORT", "ADAPTER", "UNSUPPORTED", "404")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_model)
        upper.contains("EMPTY") || upper.contains("NO_RESPONSE") ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_empty)
        upper.contains("CANCEL") ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_cancelled)
        listOf("INTERRUPT", "PROCESS_RECOVERY", "CHANNEL_DOWN")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_interrupted)
        listOf("PERMISSION", "PRIVACY", "POLICY", "DENIED", "GUARD")
            .any { upper.contains(it) } ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_blocked)
        upper.contains("CONTEXT") || upper.contains("COMPACTION") || upper.contains("TOKEN") ->
            androidx.compose.ui.res.stringResource(R.string.workbench_models_failure_context)
        else -> androidx.compose.ui.res.stringResource(
            R.string.workbench_models_failure_unknown,
            code.lowercase(Locale.US).replace('_', ' ').take(48)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeWorkbenchTab(
    code: CodeWorkbenchState,
    viewModel: WorkbenchViewModel
) {
    var projectDialog by remember { mutableStateOf(false) }
    var snapshotDialog by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<String?>(null) }
    var discardLabel by remember { mutableStateOf("") }
    var discardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var revisionToRestore by remember { mutableStateOf<CodingRevision?>(null) }
    var confirmDeleteFile by remember { mutableStateOf(false) }

    fun guarded(label: String, action: () -> Unit) {
        if (code.isDirty) {
            discardLabel = label
            discardAction = action
        } else {
            action()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_code_projects),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { projectDialog = true }) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_code_new_project))
                }
            }
        }
        if (code.projects.isEmpty()) {
            item {
                EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_code_no_projects))
            }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(code.projects, key = { it.id }) { project ->
                        FilterChip(
                            selected = project.id == code.activeProjectId,
                            onClick = {
                                if (project.id != code.activeProjectId) {
                                    guarded(project.name) { viewModel.selectProject(project.id) }
                                }
                            },
                            label = { Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { snapshotDialog = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(DroidanceIcons.History, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_code_snapshot))
                    }
                    TextButton(onClick = viewModel::refreshDiff) {
                        Icon(DroidanceIcons.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_code_refresh_diff))
                    }
                }
            }
            if (code.files.isEmpty()) {
                item {
                    EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_code_no_files))
                }
            } else {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(code.files, key = { it.path }) { file ->
                            FilterChip(
                                selected = file.path == code.selectedPath,
                                onClick = {
                                    if (file.path != code.selectedPath) {
                                        guarded(file.path) { viewModel.selectFile(file.path) }
                                    }
                                },
                                label = {
                                    Text(
                                        file.path,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 220.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }
            if (code.selectedPath != null) {
                item {
                    CodeEditorCard(code, viewModel) {
                        confirmDeleteFile = true
                    }
                }
            } else if (code.files.isNotEmpty()) {
                item {
                    EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_code_empty_select))
                }
            }
            item {
                DiffCard(code.diff, viewModel::refreshDiff)
            }
            item {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_code_history),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (code.revisions.isEmpty()) {
                item {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_code_no_history),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(code.revisions.take(10), key = { it.id }) { revision ->
                    RevisionRow(revision, onRestore = { revisionToRestore = revision })
                }
            }
        }
    }

    if (projectDialog) {
        NameInputDialog(
            title = androidx.compose.ui.res.stringResource(R.string.workbench_code_new_project),
            label = androidx.compose.ui.res.stringResource(R.string.workbench_code_project_name),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_confirm),
            onDismiss = { projectDialog = false },
            onConfirm = { name ->
                projectDialog = false
                guarded(name) { viewModel.createProject(name) }
            }
        )
    }
    if (snapshotDialog) {
        NameInputDialog(
            title = androidx.compose.ui.res.stringResource(R.string.workbench_code_snapshot),
            label = androidx.compose.ui.res.stringResource(R.string.workbench_code_snapshot_message),
            initial = androidx.compose.ui.res.stringResource(R.string.workbench_code_snapshot_default),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_code_snapshot),
            onDismiss = { snapshotDialog = false },
            onConfirm = { message ->
                snapshotDialog = false
                guarded(code.activeProjectId.orEmpty()) { viewModel.createSnapshot(message) }
            }
        )
    }
    discardAction?.let { action ->
        DroidanceDialog(
            onDismissRequest = { discardAction = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_body, discardLabel),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_code_discard_action),
            destructive = true,
            onConfirm = {
                discardAction = null
                action()
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { discardAction = null }
        )
    }
    revisionToRestore?.let { revision ->
        DroidanceDialog(
            onDismissRequest = { revisionToRestore = null },
            title = androidx.compose.ui.res.stringResource(
                R.string.workbench_code_restore_title,
                revision.sequence
            ),
            text = androidx.compose.ui.res.stringResource(
                R.string.workbench_code_restore_body,
                revision.message
            ),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_code_restore),
            destructive = true,
            onConfirm = {
                revisionToRestore = null
                viewModel.restoreRevision(revision.id)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { revisionToRestore = null }
        )
    }
    if (confirmDeleteFile) {
        val path = code.selectedPath.orEmpty()
        DroidanceDialog(
            onDismissRequest = { confirmDeleteFile = false },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_code_delete_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_code_delete_body, path),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                confirmDeleteFile = false
                viewModel.deleteSelectedFile()
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { confirmDeleteFile = false }
        )
    }
}

@Composable
private fun CodeEditorCard(
    code: CodeWorkbenchState,
    viewModel: WorkbenchViewModel,
    onDelete: () -> Unit
) {
    val unsavedLabel = androidx.compose.ui.res.stringResource(R.string.workbench_code_unsaved)
    val meta = buildString {
        append(code.selectedSha256?.take(10).orEmpty())
        if (code.isDirty) {
            append(" · ")
            append(unsavedLabel)
        }
    }
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        code.selectedPath.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (code.isDirty) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = viewModel::reloadSelectedFile) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_code_reload))
                }
            }
            OutlinedTextField(
                value = code.selectedContent,
                onValueChange = viewModel::updateSelectedContent,
                enabled = !code.selectedReadOnly,
                modifier = Modifier.fillMaxWidth().heightIn(min = 210.dp, max = 340.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            if (code.selectedReadOnly) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_code_file_readonly),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDelete) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = viewModel::saveSelectedFile,
                    enabled = code.isDirty && !code.selectedReadOnly
                ) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_save))
                }
            }
        }
    }
}

@Composable
private fun DiffCard(
    diff: CodingDiffResult?,
    onRefresh: () -> Unit
) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_code_diff_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (diff != null && diff.changes.isNotEmpty()) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.workbench_code_changes_count,
                            diff.changes.size
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(
                        DroidanceIcons.Refresh,
                        contentDescription = androidx.compose.ui.res.stringResource(R.string.workbench_refresh),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (diff == null || diff.changes.isEmpty()) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_code_no_diff),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val neutralColor = MaterialTheme.colorScheme.onSurfaceVariant
                val positiveColor = StatusSuccess
                val negativeColor = Color(0xFFD84A4A)
                val accentColor = MaterialTheme.colorScheme.primary
                diff.changes.take(8).forEach { change ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            change.path,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        DiffStatusPill(change.status)
                    }
                }
                if (diff.patch.isNotBlank()) {
                    val annotated = remember(diff.patch, neutralColor, positiveColor, negativeColor, accentColor) {
                        val lines = diff.patch.lines().take(300)
                        buildAnnotatedString {
                            lines.forEachIndexed { index, line ->
                                val color = when {
                                    line.startsWith("+++") || line.startsWith("---") ->
                                        neutralColor
                                    line.startsWith("+") -> positiveColor
                                    line.startsWith("-") -> negativeColor
                                    line.startsWith("@@") -> accentColor
                                    else -> neutralColor
                                }
                                withStyle(SpanStyle(color = color)) { append(line) }
                                if (index < lines.lastIndex) append('\n')
                            }
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                        shape = AppShapes.Small,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                annotated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffStatusPill(status: CodingDiffStatus) {
    val label = when (status) {
        CodingDiffStatus.ADDED -> R.string.workbench_code_change_added
        CodingDiffStatus.MODIFIED -> R.string.workbench_code_change_modified
        CodingDiffStatus.DELETED -> R.string.workbench_code_change_deleted
    }
    val color = when (status) {
        CodingDiffStatus.ADDED -> StatusSuccess
        CodingDiffStatus.MODIFIED -> MaterialTheme.colorScheme.primary
        CodingDiffStatus.DELETED -> MaterialTheme.colorScheme.error
    }
    Pill(
        text = androidx.compose.ui.res.stringResource(label),
        color = color
    )
}

@Composable
private fun RevisionRow(
    revision: CodingRevision,
    onRestore: () -> Unit
) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "v${revision.sequence} · ${revision.message}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    formatWorkbenchTime(revision.createdAtMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onRestore) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_code_restore))
            }
        }
    }
}

private enum class KnowledgeQueueFilter {
    ALL,
    CANDIDATE,
    VERIFIED,
    STALE,
    ARCHIVED
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KnowledgeWorkbenchTab(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel,
    onOpenConversation: (String, String?) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember {
        mutableStateOf(
            if (state.knowledgeRecords.any { it.status == DeviceKnowledgeStatus.CANDIDATE }) {
                KnowledgeQueueFilter.CANDIDATE
            } else {
                KnowledgeQueueFilter.ALL
            }
        )
    }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<DeviceKnowledgeRecord?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<DeviceKnowledgeRecord?>(null) }
    var rejectTarget by remember { mutableStateOf<DeviceKnowledgeRecord?>(null) }
    var mergeSource by remember { mutableStateOf<DeviceKnowledgeRecord?>(null) }
    var clearVoiceContacts by remember { mutableStateOf(false) }
    val voiceContactPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.previewVoiceContactImport(uri)
    }
    val counts = remember(state.knowledgeRecords) {
        state.knowledgeRecords.groupingBy { it.status }.eachCount()
    }
    val filtered = remember(state.knowledgeRecords, query, filter) {
        val needle = query.trim().lowercase()
        state.knowledgeRecords.filter { record ->
            val matchesFilter = when (filter) {
                KnowledgeQueueFilter.ALL -> true
                KnowledgeQueueFilter.CANDIDATE -> record.status == DeviceKnowledgeStatus.CANDIDATE
                KnowledgeQueueFilter.VERIFIED -> record.status == DeviceKnowledgeStatus.VERIFIED
                KnowledgeQueueFilter.STALE -> record.status == DeviceKnowledgeStatus.STALE
                KnowledgeQueueFilter.ARCHIVED -> record.status == DeviceKnowledgeStatus.ARCHIVED
            }
            val matchesQuery = needle.isEmpty() || listOf(
                record.title,
                record.summary,
                record.packageName.orEmpty(),
                record.tags.joinToString(" "),
                record.steps.joinToString(" "),
                record.facts.joinToString(" ")
            ).any { it.lowercase().contains(needle) }
            matchesFilter && matchesQuery
        }.sortedWith(
            compareBy<DeviceKnowledgeRecord> { it.status.ordinal }
                .thenByDescending { it.updatedAtMs }
        )
    }
    val pendingRecords = state.knowledgeRecords.filter { it.status == DeviceKnowledgeStatus.CANDIDATE }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "voice-contact-lexicon") {
            VoiceContactLexiconCard(
                summary = state.voiceContacts,
                busy = state.voiceContactBusy,
                onImport = {
                    voiceContactPicker.launch(
                        arrayOf("application/json", "text/plain", "application/octet-stream")
                    )
                },
                onClear = { clearVoiceContacts = true }
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_search))
                    }
                )
                Button(
                    onClick = {
                        editingRecord = null
                        editorOpen = true
                    }
                ) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_add))
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KnowledgeFilter.entries.forEach { entry ->
                    val count = when (entry.filter) {
                        KnowledgeQueueFilter.ALL -> state.knowledgeRecords.size
                        KnowledgeQueueFilter.CANDIDATE -> counts[DeviceKnowledgeStatus.CANDIDATE] ?: 0
                        KnowledgeQueueFilter.VERIFIED -> counts[DeviceKnowledgeStatus.VERIFIED] ?: 0
                        KnowledgeQueueFilter.STALE -> counts[DeviceKnowledgeStatus.STALE] ?: 0
                        KnowledgeQueueFilter.ARCHIVED -> counts[DeviceKnowledgeStatus.ARCHIVED] ?: 0
                    }
                    FilterChip(
                        selected = filter == entry.filter,
                        onClick = {
                            filter = entry.filter
                            selectedIds = emptySet()
                        },
                        label = {
                            Text("${androidx.compose.ui.res.stringResource(entry.label)} $count")
                        }
                    )
                }
            }
        }
        if (filter == KnowledgeQueueFilter.CANDIDATE && pendingRecords.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = {
                            selectedIds = if (selectedIds.size == pendingRecords.size) {
                                emptySet()
                            } else {
                                pendingRecords.mapTo(mutableSetOf()) { it.id }
                            }
                        }
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                if (selectedIds.isEmpty()) R.string.workbench_knowledge_select_all
                                else R.string.workbench_knowledge_select_none
                            )
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            val ids = selectedIds.toList()
                            selectedIds = emptySet()
                            viewModel.verifyKnowledge(ids)
                        },
                        enabled = selectedIds.isNotEmpty()
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.workbench_knowledge_selected_approve,
                                selectedIds.size
                            )
                        )
                    }
                }
            }
        }
        if (filtered.isEmpty()) {
            item {
                EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_empty))
            }
        } else {
            items(filtered, key = { it.id }) { record ->
                KnowledgeCard(
                    record = record,
                    selectable = filter == KnowledgeQueueFilter.CANDIDATE,
                    selected = record.id in selectedIds,
                    onSelectedChange = { checked ->
                        selectedIds = if (checked) selectedIds + record.id else selectedIds - record.id
                    },
                    onClick = { detailId = record.id },
                    onEdit = {
                        editingRecord = record
                        editorOpen = true
                    },
                    onVerify = { viewModel.verifyKnowledge(record.id) }
                )
            }
        }
    }

    if (editorOpen) {
        KnowledgeEditorDialog(
            initial = editingRecord,
            onDismiss = { editorOpen = false },
            onSave = { record ->
                editorOpen = false
                viewModel.upsertKnowledge(record)
            }
        )
    }
    state.voiceContactPreview?.let { preview ->
        VoiceContactImportDialog(
            preview = preview,
            busy = state.voiceContactBusy,
            existingContactCount = state.voiceContacts.contactCount,
            onDismiss = viewModel::cancelVoiceContactImport,
            onConfirm = viewModel::confirmVoiceContactImport
        )
    }
    if (clearVoiceContacts) {
        DroidanceDialog(
            onDismissRequest = { clearVoiceContacts = false },
            title = androidx.compose.ui.res.stringResource(R.string.voice_contacts_clear_title),
            text = androidx.compose.ui.res.stringResource(
                R.string.voice_contacts_clear_body,
                state.voiceContacts.contactCount,
                state.voiceContacts.correctionCount
            ),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.voice_contacts_clear_action),
            onConfirm = {
                clearVoiceContacts = false
                viewModel.clearVoiceContacts()
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { clearVoiceContacts = false },
            destructive = true,
            confirmEnabled = !state.voiceContactBusy
        )
    }
    val detail = detailId?.let { id -> state.knowledgeRecords.firstOrNull { it.id == id } }
    if (detail != null) {
        DroidanceDialog(
            onDismissRequest = { detailId = null },
            title = detail.title,
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_edit),
            onConfirm = {
                detailId = null
                editingRecord = detail
                editorOpen = true
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_close),
            onDismiss = { detailId = null }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                KnowledgeStatusPill(detail.status)
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.workbench_knowledge_confidence,
                        (detail.confidence * 100).roundToInt()
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(detail.summary, style = MaterialTheme.typography.bodyMedium)
            val sourceThread = detail.sourceThreadId
            if (sourceThread != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.workbench_knowledge_source_task,
                            detail.sourceTurnId ?: sourceThread.take(12)
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            detailId = null
                            onOpenConversation(sourceThread, detail.sourceTurnId)
                        }
                    ) {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_open_source))
                    }
                }
            } else {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_source_manual),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            detail.reviewNote?.let { note ->
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_review_note, note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            detail.packageName?.let {
                Text(
                    "${androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_package)}: $it",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            detail.appVersion?.let {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_app_version, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (detail.steps.isNotEmpty()) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_steps),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                detail.steps.forEachIndexed { index, step ->
                    Text("${index + 1}. $step", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (detail.facts.isNotEmpty()) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_facts),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                detail.facts.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
            if (detail.pitfalls.isNotEmpty()) {
                detail.pitfalls.forEach {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_knowledge_success_fail,
                    detail.successCount,
                    detail.failureCount
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = { viewModel.verifyKnowledge(detail.id) }) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_verify))
                }
                TextButton(onClick = { viewModel.staleKnowledge(detail.id) }) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_stale_action))
                }
                TextButton(
                    onClick = {
                        detailId = null
                        rejectTarget = detail
                    }
                ) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject))
                }
                TextButton(
                    onClick = {
                        detailId = null
                        mergeSource = detail
                    }
                ) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_merge))
                }
                TextButton(
                    onClick = {
                        detailId = null
                        deleteTarget = detail
                    }
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
    deleteTarget?.let { target ->
        DroidanceDialog(
            onDismissRequest = { deleteTarget = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_delete_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_delete_body, target.title),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deleteTarget = null
                viewModel.deleteKnowledge(target.id)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { deleteTarget = null }
        )
    }
    rejectTarget?.let { target ->
        KnowledgeRejectDialog(
            target = target,
            onDismiss = { rejectTarget = null },
            onConfirm = { reason ->
                rejectTarget = null
                viewModel.rejectKnowledge(target.id, reason)
            }
        )
    }
    mergeSource?.let { source ->
        KnowledgeMergeDialog(
            source = source,
            candidates = state.knowledgeRecords
                .filterNot { it.id == source.id }
                .sortedWith(
                    compareByDescending<DeviceKnowledgeRecord> {
                        it.packageName == source.packageName && it.kind == source.kind
                    }.thenByDescending { it.updatedAtMs }
                ),
            onDismiss = { mergeSource = null },
            onConfirm = { targetId ->
                mergeSource = null
                viewModel.mergeKnowledge(source.id, targetId)
            }
        )
    }
}

private data class KnowledgeFilter(
    val filter: KnowledgeQueueFilter,
    val label: Int
) {
    companion object {
        val entries = listOf(
            KnowledgeFilter(KnowledgeQueueFilter.ALL, R.string.workbench_knowledge_filter_all),
            KnowledgeFilter(KnowledgeQueueFilter.CANDIDATE, R.string.workbench_knowledge_filter_pending),
            KnowledgeFilter(KnowledgeQueueFilter.VERIFIED, R.string.workbench_knowledge_status_verified),
            KnowledgeFilter(KnowledgeQueueFilter.STALE, R.string.workbench_knowledge_status_stale),
            KnowledgeFilter(KnowledgeQueueFilter.ARCHIVED, R.string.workbench_knowledge_status_archived)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KnowledgeRejectDialog(
    target: DeviceKnowledgeRecord,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val presets = listOf(
        androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_preset_version),
        androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_preset_path),
        androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_preset_inaccurate)
    )
    var reason by remember(target.id) { mutableStateOf("") }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_title),
        text = target.title,
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_confirm),
        confirmEnabled = reason.isNotBlank(),
        destructive = true,
        onConfirm = { onConfirm(reason.trim()) },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            presets.forEach { preset ->
                FilterChip(
                    selected = reason == preset,
                    onClick = { reason = preset },
                    label = { Text(preset) }
                )
            }
        }
        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it.take(300) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            label = {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_reject_reason))
            }
        )
    }
}

@Composable
private fun KnowledgeMergeDialog(
    source: DeviceKnowledgeRecord,
    candidates: List<DeviceKnowledgeRecord>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var targetId by remember(source.id) { mutableStateOf(candidates.firstOrNull()?.id) }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_merge_title),
        text = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_merge_hint),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_merge_confirm),
        confirmEnabled = targetId != null,
        onConfirm = { targetId?.let(onConfirm) },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        if (candidates.isEmpty()) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_merge_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            candidates.take(20).forEach { candidate ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { targetId = candidate.id }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = targetId == candidate.id,
                        onClick = { targetId = candidate.id }
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            candidate.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        candidate.packageName?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    KnowledgeStatusPill(candidate.status)
                }
            }
        }
    }
}

@Composable
private fun KnowledgeCard(
    record: DeviceKnowledgeRecord,
    selectable: Boolean,
    selected: Boolean,
    onSelectedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onVerify: () -> Unit
) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectable) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = onSelectedChange
                    )
                }
                Text(
                    record.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                KnowledgeStatusPill(record.status)
            }
            Text(
                androidx.compose.ui.res.stringResource(knowledgeKindLabelRes(record.kind)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                record.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            record.packageName?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            record.reviewNote?.takeIf(String::isNotBlank)?.let { note ->
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_review_note, note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.workbench_knowledge_confidence,
                        (record.confidence * 100).roundToInt()
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_edit))
                }
                if (record.status != DeviceKnowledgeStatus.VERIFIED) {
                    TextButton(onClick = onVerify, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_verify))
                    }
                }
            }
        }
    }
}

@androidx.annotation.StringRes
private fun knowledgeKindLabelRes(kind: DeviceKnowledgeKind): Int = when (kind) {
    DeviceKnowledgeKind.APP -> R.string.workbench_knowledge_kind_app
    DeviceKnowledgeKind.SCREEN -> R.string.workbench_knowledge_kind_screen
    DeviceKnowledgeKind.WORKFLOW -> R.string.workbench_knowledge_kind_workflow
    DeviceKnowledgeKind.ACTION -> R.string.workbench_knowledge_kind_action
    DeviceKnowledgeKind.GOTCHA -> R.string.workbench_knowledge_kind_gotcha
    DeviceKnowledgeKind.TERM -> R.string.workbench_knowledge_kind_term
    DeviceKnowledgeKind.CONTACT -> R.string.workbench_knowledge_kind_contact
}

@Composable
private fun KnowledgeStatusPill(status: DeviceKnowledgeStatus) {
    val label = when (status) {
        DeviceKnowledgeStatus.CANDIDATE -> R.string.workbench_knowledge_status_candidate
        DeviceKnowledgeStatus.VERIFIED -> R.string.workbench_knowledge_status_verified
        DeviceKnowledgeStatus.STALE -> R.string.workbench_knowledge_status_stale
        DeviceKnowledgeStatus.ARCHIVED -> R.string.workbench_knowledge_status_archived
    }
    val color = when (status) {
        DeviceKnowledgeStatus.VERIFIED -> StatusSuccess
        DeviceKnowledgeStatus.CANDIDATE -> MaterialTheme.colorScheme.primary
        DeviceKnowledgeStatus.STALE -> Color(0xFFD18B24)
        DeviceKnowledgeStatus.ARCHIVED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Pill(androidx.compose.ui.res.stringResource(label), color)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceContactLexiconCard(
    summary: VoiceContactSummary,
    busy: Boolean,
    onImport: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    DroidanceIcons.Person,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.voice_contacts_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (summary.isEmpty) {
                        Text(
                            androidx.compose.ui.res.stringResource(R.string.voice_contacts_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (summary.source.isNotBlank()) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.voice_contacts_source,
                                summary.source
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!summary.isEmpty) {
                    IconButton(onClick = onClear, enabled = !busy) {
                        Icon(
                            DroidanceIcons.Trash,
                            contentDescription = androidx.compose.ui.res.stringResource(
                                R.string.voice_contacts_clear_content_description
                            ),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (!summary.isEmpty) {
                VoiceContactStatsRow(
                    contactCount = summary.contactCount,
                    aliasCount = summary.aliasCount,
                    ambiguousGroupCount = summary.ambiguousGroupCount,
                    needsReviewCount = summary.needsReviewCount,
                    correctionCount = summary.correctionCount
                )
            }
            OutlinedButton(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        DroidanceIcons.FileText,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    androidx.compose.ui.res.stringResource(
                        if (summary.isEmpty) R.string.voice_contacts_import
                        else R.string.voice_contacts_update
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceContactStatsRow(
    contactCount: Int,
    aliasCount: Int,
    ambiguousGroupCount: Int,
    needsReviewCount: Int,
    correctionCount: Int
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Pill(
            androidx.compose.ui.res.stringResource(R.string.voice_contacts_count, contactCount),
            MaterialTheme.colorScheme.primary
        )
        if (aliasCount > 0) {
            Pill(
                androidx.compose.ui.res.stringResource(R.string.voice_contacts_alias_count, aliasCount),
                MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (ambiguousGroupCount > 0) {
            Pill(
                androidx.compose.ui.res.stringResource(
                    R.string.voice_contacts_ambiguous_groups,
                    ambiguousGroupCount
                ),
                Color(0xFFD18B24)
            )
        }
        if (needsReviewCount > 0) {
            Pill(
                androidx.compose.ui.res.stringResource(
                    R.string.voice_contacts_needs_review,
                    needsReviewCount
                ),
                MaterialTheme.colorScheme.error
            )
        }
        if (correctionCount > 0) {
            Pill(
                androidx.compose.ui.res.stringResource(
                    R.string.voice_contacts_corrections,
                    correctionCount
                ),
                StatusSuccess
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceContactImportDialog(
    preview: VoiceContactImportPreview,
    busy: Boolean,
    existingContactCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (VoiceContactImportMode) -> Unit
) {
    var mode by remember(preview) {
        mutableStateOf(
            if (existingContactCount == 0) VoiceContactImportMode.REPLACE
            else VoiceContactImportMode.MERGE
        )
    }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(R.string.voice_contacts_import_title),
        confirmLabel = androidx.compose.ui.res.stringResource(
            if (busy) R.string.voice_contacts_importing else R.string.voice_contacts_import_confirm
        ),
        onConfirm = { onConfirm(mode) },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss,
        confirmEnabled = !busy,
        dismissEnabled = !busy
    ) {
        if (preview.source.isNotBlank()) {
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.voice_contacts_source,
                    preview.source
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        VoiceContactStatsRow(
            contactCount = preview.contactCount,
            aliasCount = preview.aliasCount,
            ambiguousGroupCount = preview.ambiguousGroupCount,
            needsReviewCount = preview.needsReviewCount,
            correctionCount = 0
        )
        Text(
            androidx.compose.ui.res.stringResource(R.string.voice_contacts_import_mode),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val modes = VoiceContactImportMode.entries
            modes.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = mode == option,
                    onClick = { mode = option },
                    shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                    enabled = !busy,
                    label = {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                when (option) {
                                    VoiceContactImportMode.MERGE -> R.string.voice_contacts_mode_merge
                                    VoiceContactImportMode.REPLACE -> R.string.voice_contacts_mode_replace
                                }
                            )
                        )
                    }
                )
            }
        }
        Text(
            androidx.compose.ui.res.stringResource(
                when (mode) {
                    VoiceContactImportMode.MERGE -> R.string.voice_contacts_mode_merge_detail
                    VoiceContactImportMode.REPLACE -> R.string.voice_contacts_mode_replace_detail
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun KnowledgeEditorDialog(
    initial: DeviceKnowledgeRecord?,
    onDismiss: () -> Unit,
    onSave: (DeviceKnowledgeRecord) -> Unit
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var summary by remember(initial?.id) { mutableStateOf(initial?.summary.orEmpty()) }
    var packageName by remember(initial?.id) { mutableStateOf(initial?.packageName.orEmpty()) }
    var steps by remember(initial?.id) { mutableStateOf(initial?.steps.orEmpty().joinToString("\n")) }
    var facts by remember(initial?.id) { mutableStateOf(initial?.facts.orEmpty().joinToString("\n")) }
    var tags by remember(initial?.id) { mutableStateOf(initial?.tags.orEmpty().joinToString(", ")) }
    var verified by remember(initial?.id) {
        mutableStateOf(initial?.status == DeviceKnowledgeStatus.VERIFIED)
    }
    var invalid by remember { mutableStateOf(false) }

    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(
            if (initial == null) R.string.workbench_knowledge_add else R.string.common_edit
        ),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_save),
        onConfirm = {
            val packagePattern = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
            val cleanPackage = packageName.trim().takeIf(String::isNotBlank)
            if (title.isBlank() || summary.isBlank() ||
                (cleanPackage != null && !packagePattern.matches(cleanPackage))
            ) {
                invalid = true
            } else {
                val now = System.currentTimeMillis()
                val base = initial ?: DeviceKnowledgeRecord(
                    id = "user-${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    kind = DeviceKnowledgeKind.WORKFLOW,
                    title = title.trim(),
                    summary = summary.trim(),
                    createdAtMs = now,
                    updatedAtMs = now
                )
                val nextStatus = when {
                    verified -> DeviceKnowledgeStatus.VERIFIED
                    initial != null && initial.status != DeviceKnowledgeStatus.VERIFIED -> initial.status
                    else -> DeviceKnowledgeStatus.CANDIDATE
                }
                onSave(
                    base.copy(
                        title = title.trim(),
                        summary = summary.trim(),
                        packageName = cleanPackage,
                        steps = steps.lines().map(String::trim).filter(String::isNotBlank),
                        facts = facts.lines().map(String::trim).filter(String::isNotBlank),
                        tags = tags.split(',').map(String::trim).filter(String::isNotBlank).map(String::lowercase),
                        status = nextStatus,
                        confidence = if (verified) maxOf(base.confidence, 0.9) else base.confidence,
                        sourceRefs = (base.sourceRefs + "manual:workbench").distinct(),
                        lastVerifiedAtMs = if (verified) now else base.lastVerifiedAtMs
                    )
                )
            }
        },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        if (invalid) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        OutlinedTextField(
            value = title,
            onValueChange = { title = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_title)) }
        )
        OutlinedTextField(
            value = summary,
            onValueChange = { summary = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_summary)) }
        )
        OutlinedTextField(
            value = packageName,
            onValueChange = { packageName = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_package)) }
        )
        OutlinedTextField(
            value = steps,
            onValueChange = { steps = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 6,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_steps)) }
        )
        OutlinedTextField(
            value = facts,
            onValueChange = { facts = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_facts)) }
        )
        OutlinedTextField(
            value = tags,
            onValueChange = { tags = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_tags)) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_knowledge_verified_toggle),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            Switch(checked = verified, onCheckedChange = { verified = it })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvaluationWorkbenchTab(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel
) {
    val context = LocalContext.current
    var editorOpen by remember { mutableStateOf(false) }
    var editingCase by remember { mutableStateOf<EvaluationCaseDefinition?>(null) }
    var deleteCase by remember { mutableStateOf<EvaluationCaseDefinition?>(null) }
    val latestByCase = remember(state.evaluations.results) {
        state.evaluations.results.groupBy { it.caseId }.mapValues { it.value.lastOrNull() }
    }
    val caseNames = remember(state.evaluations.cases) {
        state.evaluations.cases.associate { it.id to it.name }
    }
    val metrics = remember(state.evaluations) {
        com.droidance.core.agent.evaluation.EvaluationMetricsCalculator.summarize(state.evaluations)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_eval_cases),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = viewModel::reevaluateLatest) {
                    Icon(DroidanceIcons.Play, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_rerun))
                }
                TextButton(
                    onClick = {
                        editingCase = null
                        editorOpen = true
                    }
                ) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_add))
                }
            }
        }
        if (metrics.resultCount > 0) {
            item {
                Surface(
                    shape = AppShapes.Small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(R.string.workbench_eval_summary_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.workbench_eval_summary_line,
                                metrics.resultCount,
                                (metrics.passRate * 100).roundToInt(),
                                (metrics.averageScore * 100).roundToInt()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.workbench_eval_summary_runtime,
                                "%.1f".format(Locale.getDefault(), metrics.averageToolCalls),
                                metrics.averageDurationMillis,
                                metrics.totalInputTokens + metrics.totalOutputTokens
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (metrics.regressions > 0) {
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    R.string.workbench_eval_summary_regressions,
                                    metrics.regressions
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
        if (state.evaluations.cases.isEmpty()) {
            item {
                EmptyWorkbenchState(androidx.compose.ui.res.stringResource(R.string.workbench_eval_empty))
            }
        } else {
            items(state.evaluations.cases, key = { it.id }) { evaluationCase ->
                EvaluationCaseCard(
                    evaluationCase = evaluationCase,
                    latest = latestByCase[evaluationCase.id],
                    onEdit = {
                        editingCase = evaluationCase
                        editorOpen = true
                    },
                    onAcceptBaseline = { viewModel.acceptBaseline(evaluationCase.id) },
                    onDelete = { deleteCase = evaluationCase },
                    onRun = {
                        context.startActivity(
                            android.content.Intent(context, com.droidance.MainActivity::class.java)
                                .addFlags(
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                                )
                                .putExtra(com.droidance.MainActivity.EXTRA_PREFILL_PROMPT, evaluationCase.prompt)
                        )
                    }
                )
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_eval_latest_results),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        val recent = state.evaluations.results.takeLast(8).reversed()
        if (recent.isEmpty()) {
            item {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_eval_no_results),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(recent, key = { it.resultId }) { result ->
                RecentEvaluationRow(
                    result = result,
                    caseName = if (result.caseId == RUNTIME_HEALTH_CASE_ID) {
                        androidx.compose.ui.res.stringResource(R.string.workbench_eval_trace_health)
                    } else caseNames[result.caseId] ?: result.caseId
                )
            }
        }
    }

    if (editorOpen) {
        EvaluationCaseEditorDialog(
            initial = editingCase,
            onDismiss = { editorOpen = false },
            onSave = { evaluationCase ->
                editorOpen = false
                viewModel.upsertEvaluationCase(evaluationCase)
            }
        )
    }
    deleteCase?.let { target ->
        DroidanceDialog(
            onDismissRequest = { deleteCase = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_eval_delete_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_eval_delete_body, target.name),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deleteCase = null
                viewModel.deleteEvaluationCase(target.id)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { deleteCase = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EvaluationCaseCard(
    evaluationCase: EvaluationCaseDefinition,
    latest: TaskEvaluationResult?,
    onEdit: () -> Unit,
    onAcceptBaseline: () -> Unit,
    onDelete: () -> Unit,
    onRun: () -> Unit
) {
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
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        evaluationCase.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        evaluationCase.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (latest != null) {
                    ResultPill(latest.passed)
                }
            }
            if (latest != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.workbench_eval_score,
                            (latest.score * 100).roundToInt()
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    latest.comparison?.let { ComparisonPill(it) }
                }
                latest.criteria.filterNot { it.passed }.take(2).forEach { criterion ->
                    Text(
                        criterion.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TextButton(onClick = onRun) {
                    Icon(DroidanceIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_run_case))
                }
                TextButton(onClick = onEdit) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_edit))
                }
                if (latest != null) {
                    TextButton(onClick = onAcceptBaseline) {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_accept_baseline))
                    }
                }
                TextButton(onClick = onDelete) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentEvaluationRow(
    result: TaskEvaluationResult,
    caseName: String
) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    caseName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${result.traceId.takeLast(12)} · ${formatWorkbenchTime(result.evaluatedAtMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_eval_score,
                    (result.score * 100).roundToInt()
                ),
                style = MaterialTheme.typography.labelMedium
            )
            ResultPill(result.passed)
        }
    }
}

@Composable
private fun ResultPill(passed: Boolean) {
    Pill(
        text = androidx.compose.ui.res.stringResource(
            if (passed) R.string.workbench_eval_pass else R.string.workbench_eval_fail
        ),
        color = if (passed) StatusSuccess else MaterialTheme.colorScheme.error
    )
}

@Composable
private fun ComparisonPill(comparison: EvaluationComparison) {
    val label = when (comparison.kind) {
        NEW_BASELINE -> R.string.workbench_eval_comparison_new
        IMPROVED -> R.string.workbench_eval_comparison_improved
        UNCHANGED -> R.string.workbench_eval_comparison_unchanged
        REGRESSED -> R.string.workbench_eval_comparison_regressed
    }
    val color = when (comparison.kind) {
        NEW_BASELINE -> MaterialTheme.colorScheme.primary
        IMPROVED -> StatusSuccess
        UNCHANGED -> MaterialTheme.colorScheme.onSurfaceVariant
        REGRESSED -> MaterialTheme.colorScheme.error
    }
    Pill(androidx.compose.ui.res.stringResource(label), color)
}

@Composable
private fun EvaluationCaseEditorDialog(
    initial: EvaluationCaseDefinition?,
    onDismiss: () -> Unit,
    onSave: (EvaluationCaseDefinition) -> Unit
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var prompt by remember(initial?.id) { mutableStateOf(initial?.prompt.orEmpty()) }
    var statuses by remember(initial?.id) {
        mutableStateOf(initial?.expectedTerminalStatuses.orEmpty().joinToString(", ").ifBlank { "done" })
    }
    var requiredTools by remember(initial?.id) {
        mutableStateOf(initial?.requiredTools.orEmpty().joinToString(", "))
    }
    var forbiddenTools by remember(initial?.id) {
        mutableStateOf(initial?.forbiddenTools.orEmpty().joinToString(", "))
    }
    var requiredTerms by remember(initial?.id) {
        mutableStateOf(initial?.requiredReplyTerms.orEmpty().joinToString(", "))
    }
    var forbiddenTerms by remember(initial?.id) {
        mutableStateOf(initial?.forbiddenReplyTerms.orEmpty().joinToString(", "))
    }
    var maxTools by remember(initial?.id) { mutableStateOf(initial?.maxToolCalls?.toString().orEmpty()) }
    var minimumScore by remember(initial?.id) { mutableStateOf((initial?.minimumScore ?: 0.75).toString()) }
    var invalid by remember { mutableStateOf(false) }

    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(
            if (initial == null) R.string.workbench_eval_add else R.string.common_edit
        ),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_save),
        onConfirm = {
            val score = minimumScore.trim().toDoubleOrNull()
            val max = maxTools.trim().takeIf(String::isNotEmpty)?.toIntOrNull()
            if (name.isBlank() || prompt.isBlank() || score == null || score !in 0.0..1.0 ||
                (maxTools.isNotBlank() && (max == null || max < 0))
            ) {
                invalid = true
            } else {
                val now = System.currentTimeMillis()
                val base = initial ?: EvaluationCaseDefinition(
                    id = "case-${UUID.randomUUID().toString().replace("-", "").take(10)}",
                    name = name.trim(),
                    prompt = prompt.trim(),
                    createdAtMs = now,
                    updatedAtMs = now
                )
                onSave(
                    base.copy(
                        name = name.trim(),
                        prompt = prompt.trim(),
                        expectedTerminalStatuses = csv(statuses).map(String::lowercase),
                        requiredTools = csv(requiredTools),
                        forbiddenTools = csv(forbiddenTools),
                        requiredReplyTerms = csv(requiredTerms),
                        forbiddenReplyTerms = csv(forbiddenTerms),
                        maxToolCalls = max,
                        minimumScore = score
                    )
                )
            }
        },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        if (invalid) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_eval_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_name)) }
        )
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_prompt)) }
        )
        EditorField(statuses, { statuses = it }, R.string.workbench_eval_expected_statuses)
        EditorField(requiredTools, { requiredTools = it }, R.string.workbench_eval_required_tools)
        EditorField(forbiddenTools, { forbiddenTools = it }, R.string.workbench_eval_forbidden_tools)
        EditorField(requiredTerms, { requiredTerms = it }, R.string.workbench_eval_required_terms)
        EditorField(forbiddenTerms, { forbiddenTerms = it }, R.string.workbench_eval_forbidden_terms)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = maxTools,
                onValueChange = { maxTools = it; invalid = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_max_tools)) }
            )
            OutlinedTextField(
                value = minimumScore,
                onValueChange = { minimumScore = it; invalid = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_eval_min_score)) }
            )
        }
    }
}

@Composable
private fun EditorField(
    value: String,
    onChange: (String) -> Unit,
    label: Int
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(androidx.compose.ui.res.stringResource(label)) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApprovalWorkbenchTab(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel,
    onOpenConversation: (String, String?) -> Unit
) {
    var section by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            SegmentedButton(
                selected = section == 0,
                onClick = { section = 0 },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
            ) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_approvals_section_approvals))
            }
            SegmentedButton(
                selected = section == 1,
                onClick = { section = 1 },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
            ) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_approvals_section_privacy))
            }
            SegmentedButton(
                selected = section == 2,
                onClick = { section = 2 },
                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
            ) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_approvals_section_orchestration))
            }
        }
        when (section) {
            0 -> ApprovalPolicyContent(state, viewModel)
            1 -> PrivacyWorkbenchContent(state, viewModel)
            else -> OrchestrationWorkbenchContent(state, viewModel, onOpenConversation)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalPolicyContent(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_approvals_pending),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
        val pending = state.pendingApproval
        if (pending == null) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_approvals_none)
                )
            }
        } else {
            item {
                PendingApprovalCard(pending, viewModel::respondToApproval)
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_approvals_policy),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        items(state.approvalRules, key = { "${it.capability.name}:${it.tools.joinToString()}" }) { rule ->
            ApprovalPolicyCard(rule)
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_approvals_shell_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrivacyWorkbenchContent(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel
) {
    var editorOpen by remember { mutableStateOf(false) }
    var editingPolicy by remember { mutableStateOf<AppPrivacyPolicy?>(null) }
    var deletePolicy by remember { mutableStateOf<AppPrivacyPolicy?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_privacy_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    editingPolicy = null
                    editorOpen = true
                }) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_privacy_add))
                }
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (state.privacyPolicies.isEmpty()) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_privacy_empty)
                )
            }
        } else {
            items(state.privacyPolicies, key = { it.packageName }) { policy ->
                PrivacyPolicyCard(
                    policy = policy,
                    onEdit = {
                        editingPolicy = policy
                        editorOpen = true
                    },
                    onDelete = { deletePolicy = policy }
                )
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_privacy_clear_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }

    if (editorOpen) {
        PrivacyPolicyEditorDialog(
            initial = editingPolicy,
            onDismiss = { editorOpen = false },
            onSave = { policy ->
                editorOpen = false
                viewModel.upsertPrivacyPolicy(policy)
            }
        )
    }
    deletePolicy?.let { policy ->
        DroidanceDialog(
            onDismissRequest = { deletePolicy = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_privacy_delete_title),
            text = androidx.compose.ui.res.stringResource(
                R.string.workbench_privacy_delete_body,
                policy.appLabel.ifBlank { policy.packageName }
            ),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deletePolicy = null
                viewModel.deletePrivacyPolicy(policy.packageName)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { deletePolicy = null }
        )
    }
}

@Composable
private fun PrivacyPolicyCard(
    policy: AppPrivacyPolicy,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val (modeLabel, modeColor) = privacyModePresentation(policy.mode)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        policy.appLabel.ifBlank { policy.packageName },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (policy.appLabel.isNotBlank()) {
                        Text(
                            policy.packageName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                StatusTextPill(modeLabel, modeColor)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onEdit) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_edit))
                }
                TextButton(onClick = onDelete) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun privacyModePresentation(mode: AppPrivacyMode): Pair<String, Color> = when (mode) {
    AppPrivacyMode.ALLOW ->
        androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_allow) to StatusSuccess
    AppPrivacyMode.NO_SCREEN ->
        androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_no_screen) to Color(0xFFD18B24)
    AppPrivacyMode.BLOCK ->
        androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_block) to MaterialTheme.colorScheme.error
}

@Composable
private fun PrivacyPolicyEditorDialog(
    initial: AppPrivacyPolicy?,
    onDismiss: () -> Unit,
    onSave: (AppPrivacyPolicy) -> Unit
) {
    var packageName by remember(initial) { mutableStateOf(initial?.packageName.orEmpty()) }
    var appLabel by remember(initial) { mutableStateOf(initial?.appLabel.orEmpty()) }
    var mode by remember(initial) { mutableStateOf(initial?.mode ?: AppPrivacyMode.NO_SCREEN) }
    val valid = packageName.trim().matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(
            if (initial == null) R.string.workbench_privacy_add_title else R.string.workbench_privacy_edit_title
        ),
        text = androidx.compose.ui.res.stringResource(R.string.workbench_privacy_dialog_note),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_save),
        onConfirm = {
            onSave(
                AppPrivacyPolicy(
                    packageName = packageName.trim(),
                    appLabel = appLabel.trim(),
                    mode = mode
                )
            )
        },
        confirmEnabled = valid,
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = packageName,
            onValueChange = { packageName = it.take(200) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_privacy_package)) },
            placeholder = { Text("com.example.app") },
            isError = packageName.isNotBlank() && !valid,
            supportingText = if (packageName.isNotBlank() && !valid) {
                { Text(androidx.compose.ui.res.stringResource(R.string.workbench_privacy_invalid_package)) }
            } else null,
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        OutlinedTextField(
            value = appLabel,
            onValueChange = { appLabel = it.take(120) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_privacy_label)) },
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        AppPrivacyMode.entries.forEach { option ->
            val (label, _) = privacyModePresentation(option)
            val description = when (option) {
                AppPrivacyMode.ALLOW ->
                    androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_allow_desc)
                AppPrivacyMode.NO_SCREEN ->
                    androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_no_screen_desc)
                AppPrivacyMode.BLOCK ->
                    androidx.compose.ui.res.stringResource(R.string.workbench_privacy_mode_block_desc)
            }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { mode = option }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RadioButton(selected = mode == option, onClick = { mode = option })
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        description,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrchestrationWorkbenchContent(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel,
    onOpenConversation: (String, String?) -> Unit
) {
    var editorOpen by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerRecord?>(null) }
    var deleteServer by remember { mutableStateOf<McpServerRecord?>(null) }
    var testServerId by remember { mutableStateOf<String?>(null) }
    var workerEditorOpen by remember { mutableStateOf(false) }
    var editingWorker by remember { mutableStateOf<RemoteWorkerConfig?>(null) }
    var deleteWorker by remember { mutableStateOf<RemoteWorkerConfig?>(null) }
    val registry = state.mcpRegistry

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        editingServer = null
                        editorOpen = true
                    }
                ) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_add))
                }
            }
        }
        if (registry.servers.isEmpty()) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_empty)
                )
            }
        } else {
            items(registry.servers, key = { it.id }) { server ->
                McpServerCard(
                    server = server,
                    tools = registry.tools.filter { it.serverId == server.id },
                    testing = testServerId == server.id,
                    onEdit = {
                        editingServer = server
                        editorOpen = true
                    },
                    onOpenTest = {
                        testServerId = if (testServerId == server.id) null else server.id
                    },
                    onDiscover = { viewModel.discoverMcpTools(server.id) },
                    onDelete = { deleteServer = server }
                )
            }
        }
        val testServer = registry.servers.firstOrNull { it.id == testServerId }
        if (testServer != null) {
            item {
                McpTestBench(
                    server = testServer,
                    tools = registry.tools.filter { it.serverId == testServer.id },
                    testState = state.mcpTest,
                    onSetPolicy = viewModel::setMcpToolApprovalMode,
                    onRun = viewModel::runMcpToolTest
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_remote_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    editingWorker = null
                    workerEditorOpen = true
                }) {
                    Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_add))
                }
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_remote_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (state.remoteWorkers.isEmpty()) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_remote_empty)
                )
            }
        } else {
            items(state.remoteWorkers, key = { it.id }) { worker ->
                RemoteWorkerCard(
                    worker = worker,
                    onEdit = {
                        editingWorker = worker
                        workerEditorOpen = true
                    },
                    onToggle = { enabled -> viewModel.setRemoteWorkerEnabled(worker.id, enabled) },
                    onDelete = { deleteWorker = worker }
                )
            }
        }
        item {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_subagents_runs_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        if (state.subagentRuns.isEmpty()) {
            item {
                EmptyWorkbenchState(
                    androidx.compose.ui.res.stringResource(R.string.workbench_subagents_empty)
                )
            }
        } else {
            items(state.subagentRuns.take(12), key = { it.id }) { run ->
                SubagentRunCard(
                    run = run,
                    onCancel = { viewModel.cancelSubagentRun(run.id) },
                    onRetry = { viewModel.retrySubagentRun(run) },
                    onOpenSource = {
                        val threadId = run.threadId
                        if (threadId != null) onOpenConversation(threadId, run.turnId)
                    }
                )
            }
        }
        item {
            Surface(
                shape = AppShapes.Small,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_orch_subagents_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_orch_subagents_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (editorOpen) {
        McpServerEditorDialog(
            initial = editingServer,
            newId = { viewModel.newMcpServerId() },
            onDismiss = { editorOpen = false },
            onSave = { server ->
                editorOpen = false
                viewModel.saveMcpServer(server)
            }
        )
    }
    deleteServer?.let { server ->
        DroidanceDialog(
            onDismissRequest = { deleteServer = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_orch_delete_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_orch_delete_body, server.name),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deleteServer = null
                viewModel.deleteMcpServer(server.id)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { deleteServer = null }
        )
    }
    if (workerEditorOpen) {
        RemoteWorkerEditorDialog(
            initial = editingWorker,
            onDismiss = { workerEditorOpen = false },
            onSave = { worker ->
                workerEditorOpen = false
                viewModel.saveRemoteWorker(worker)
            }
        )
    }
    deleteWorker?.let { worker ->
        DroidanceDialog(
            onDismissRequest = { deleteWorker = null },
            title = androidx.compose.ui.res.stringResource(R.string.workbench_remote_delete_title),
            text = androidx.compose.ui.res.stringResource(R.string.workbench_remote_delete_body, worker.name),
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deleteWorker = null
                viewModel.deleteRemoteWorker(worker.id)
            },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
            onDismiss = { deleteWorker = null }
        )
    }
}

@Composable
private fun RemoteWorkerCard(
    worker: RemoteWorkerConfig,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.Card,
        color = MaterialTheme.colorScheme.surface,
        border = droidanceCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        worker.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        RemoteTaskProtocol.redactEndpoint(worker.endpoint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = worker.enabled, onCheckedChange = onToggle)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusTextPill(
                    androidx.compose.ui.res.stringResource(
                        if (worker.enabled) R.string.workbench_remote_enabled else R.string.workbench_remote_disabled
                    ),
                    if (worker.enabled) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onEdit) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_edit))
                }
                TextButton(onClick = onDelete) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteWorkerEditorDialog(
    initial: RemoteWorkerConfig?,
    onDismiss: () -> Unit,
    onSave: (RemoteWorkerConfig) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var endpoint by remember(initial) { mutableStateOf(initial?.endpoint.orEmpty()) }
    var token by remember(initial) { mutableStateOf(initial?.token.orEmpty()) }
    var enabled by remember(initial) { mutableStateOf(initial?.enabled ?: true) }
    val trimmedEndpoint = endpoint.trim()
    val endpointValid = (trimmedEndpoint.startsWith("https://") && trimmedEndpoint.length > "https://".length) ||
        (trimmedEndpoint.startsWith("http://") && trimmedEndpoint.length > "http://".length)
    val valid = name.trim().isNotEmpty() && endpointValid
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(
            if (initial == null) R.string.workbench_remote_add_title else R.string.workbench_remote_edit_title
        ),
        text = androidx.compose.ui.res.stringResource(R.string.workbench_remote_dialog_note),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_save),
        onConfirm = {
            onSave(
                RemoteWorkerConfig(
                    id = initial?.id.orEmpty(),
                    name = name.trim(),
                    endpoint = trimmedEndpoint.trimEnd('/'),
                    token = token.trim(),
                    enabled = enabled,
                    createdAtMs = initial?.createdAtMs ?: 0L,
                    updatedAtMs = initial?.updatedAtMs ?: 0L
                )
            )
        },
        confirmEnabled = valid,
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(80) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_name)) },
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = { endpoint = it.take(300) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_endpoint)) },
            placeholder = { Text("https://your-server.example.com") },
            isError = endpoint.isNotBlank() && !endpointValid,
            supportingText = if (endpoint.isNotBlank() && !endpointValid) {
                { Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_invalid)) }
            } else null,
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it.take(500) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_token)) },
            placeholder = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_remote_token_hint)) },
            visualTransformation = PasswordVisualTransformation(),
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_remote_enable),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpServerCard(
    server: McpServerRecord,
    tools: List<McpToolRecord>,
    testing: Boolean,
    onEdit: () -> Unit,
    onOpenTest: () -> Unit,
    onDiscover: () -> Unit,
    onDelete: () -> Unit
) {
    val status = when (server.lastConnectionState) {
        McpConnectionState.UNKNOWN -> McpStatus(
            R.string.workbench_orch_status_unknown,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        McpConnectionState.CONNECTED -> McpStatus(
            R.string.workbench_orch_status_connected,
            StatusSuccess
        )
        McpConnectionState.ERROR -> McpStatus(
            R.string.workbench_orch_status_error,
            MaterialTheme.colorScheme.error
        )
    }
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
                    server.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Pill(androidx.compose.ui.res.stringResource(status.label), status.color)
            }
            Text(
                server.url,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_tools, tools.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!server.enabled) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_disabled),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            server.lastError?.takeIf(String::isNotBlank)?.let { error ->
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            tools.take(5).forEach { tool ->
                Column {
                    Text(
                        tool.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    if (tool.description.isNotBlank()) {
                        Text(
                            tool.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TextButton(onClick = onOpenTest) {
                    Text(
                        androidx.compose.ui.res.stringResource(
                            if (testing) R.string.common_close
                            else R.string.workbench_mcp_test_open
                        )
                    )
                }
                TextButton(onClick = onDiscover) {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_discover))
                }
                TextButton(onClick = onEdit) {
                    Text(androidx.compose.ui.res.stringResource(R.string.common_edit))
                }
                TextButton(onClick = onDelete) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpTestBench(
    server: McpServerRecord,
    tools: List<McpToolRecord>,
    testState: McpToolTestState,
    onSetPolicy: (String, String, McpToolApprovalMode) -> Unit,
    onRun: (String, String, String) -> Unit
) {
    var selectedToolName by remember(server.id, tools.map { it.name }) {
        mutableStateOf(tools.firstOrNull()?.name)
    }
    val selectedTool = tools.firstOrNull { it.name == selectedToolName }
        ?: tools.firstOrNull()
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_title, server.name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (tools.isEmpty()) {
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_no_tools),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (selectedTool != null) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tools, key = { it.name }) { tool ->
                        FilterChip(
                            selected = tool.name == selectedTool.name,
                            onClick = { selectedToolName = tool.name },
                            label = { Text(tool.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                if (selectedTool.description.isNotBlank()) {
                    Text(
                        selectedTool.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_mcp_policy_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        McpToolApprovalMode.entries.forEach { mode ->
                            FilterChip(
                                selected = selectedTool.approvalMode == mode,
                                onClick = {
                                    onSetPolicy(server.id, selectedTool.name, mode)
                                },
                                label = { Text(mcpApprovalModeLabel(mode)) }
                            )
                        }
                    }
                }
                Text(
                    androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_manual_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                McpTestForm(
                    server = server,
                    tool = selectedTool,
                    testState = testState,
                    onRun = onRun
                )
            }
        }
    }
}

@Composable
private fun mcpApprovalModeLabel(mode: McpToolApprovalMode): String = when (mode) {
    McpToolApprovalMode.TASK ->
        androidx.compose.ui.res.stringResource(R.string.workbench_mcp_policy_task)
    McpToolApprovalMode.ONCE ->
        androidx.compose.ui.res.stringResource(R.string.workbench_mcp_policy_once)
    McpToolApprovalMode.BLOCK ->
        androidx.compose.ui.res.stringResource(R.string.workbench_mcp_policy_block)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpTestForm(
    server: McpServerRecord,
    tool: McpToolRecord,
    testState: McpToolTestState,
    onRun: (String, String, String) -> Unit
) {
    val toolKey = "${tool.serverId}:${tool.name}:${tool.inputSchemaJson.hashCode()}"
    val schema = remember(toolKey) { parseMcpTestSchema(tool.inputSchemaJson) }
    val textValues = remember(toolKey) {
        mutableStateMapOf<String, String>().apply {
            schema.fields.forEach { field ->
                if (field.type != "boolean") {
                    put(
                        field.name,
                        when (field.type) {
                            "object" -> field.defaultValue ?: "{}"
                            "array" -> field.defaultValue ?: "[]"
                            else -> field.defaultValue.orEmpty()
                        }
                    )
                }
            }
        }
    }
    val booleanValues = remember(toolKey) {
        mutableStateMapOf<String, Boolean>().apply {
            schema.fields.filter { it.type == "boolean" }.forEach { field ->
                put(field.name, field.defaultValue?.toBooleanStrictOrNull() ?: false)
            }
        }
    }
    var advanced by remember(toolKey) { mutableStateOf(!schema.hasStructuredFields) }
    var advancedJson by remember(toolKey) { mutableStateOf("{}") }
    var formError by remember(toolKey) { mutableStateOf<String?>(null) }
    val argumentsResult = if (advanced || !schema.hasStructuredFields) {
        runCatching {
            val parsed = Json.parseToJsonElement(advancedJson)
            if (parsed !is JsonObject) error("JSON must be an object")
            parsed
        }
    } else {
        buildMcpTestArguments(schema, textValues, booleanValues)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (schema.hasStructuredFields) {
            TextButton(
                onClick = {
                    if (!advanced) {
                        argumentsResult.getOrNull()?.let { advancedJson = it.toString() }
                    }
                    advanced = !advanced
                    formError = null
                },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(
                        if (advanced) R.string.workbench_mcp_test_form
                        else R.string.workbench_mcp_test_advanced
                    )
                )
            }
        }
        if (advanced || !schema.hasStructuredFields) {
            OutlinedTextField(
                value = advancedJson,
                onValueChange = {
                    advancedJson = it
                    formError = null
                },
                modifier = Modifier.fillMaxWidth(),
                minLines = 4,
                maxLines = 10,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                label = {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_json_input))
                }
            )
        } else {
            schema.fields.forEach { field ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (field.required) {
                            androidx.compose.ui.res.stringResource(
                                R.string.workbench_mcp_test_required,
                                field.name
                            )
                        } else field.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    if (field.description.isNotBlank()) {
                        Text(
                            field.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    when {
                        field.type == "boolean" -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Spacer(Modifier.weight(1f))
                                Switch(
                                    checked = booleanValues[field.name] ?: false,
                                    onCheckedChange = {
                                        booleanValues[field.name] = it
                                        formError = null
                                    }
                                )
                            }
                        }
                        field.enumValues.isNotEmpty() -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                field.enumValues.forEach { option ->
                                    FilterChip(
                                        selected = textValues[field.name] == option,
                                        onClick = {
                                            textValues[field.name] = option
                                            formError = null
                                        },
                                        label = { Text(option) }
                                    )
                                }
                            }
                        }
                        field.type == "object" || field.type == "array" -> {
                            OutlinedTextField(
                                value = textValues[field.name].orEmpty(),
                                onValueChange = {
                                    textValues[field.name] = it
                                    formError = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2,
                                maxLines = 6,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace
                                )
                            )
                        }
                        else -> {
                            OutlinedTextField(
                                value = textValues[field.name].orEmpty(),
                                onValueChange = {
                                    textValues[field.name] = it
                                    formError = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                    }
                }
            }
        }
        formError?.let { error ->
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_invalid, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Button(
                onClick = {
                    argumentsResult.fold(
                        onSuccess = {
                            formError = null
                            onRun(server.id, tool.name, it.toString())
                        },
                        onFailure = {
                            formError = it.message ?: it.javaClass.simpleName
                        }
                    )
                },
                enabled = !testState.running
            ) {
                if (testState.running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_running))
                } else {
                    Text(androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_run))
                }
            }
        }

        if (testState.serverId == server.id && testState.toolName == tool.name) {
            McpTestResultView(testState)
        }
        val history = testState.history.filter {
            it.serverId == server.id && it.toolName == tool.name
        }.take(5)
        if (history.isNotEmpty()) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_history),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium
            )
            history.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Pill(
                        androidx.compose.ui.res.stringResource(
                            if (item.isError) R.string.workbench_mcp_test_failed
                            else R.string.workbench_mcp_test_success
                        ),
                        if (item.isError) MaterialTheme.colorScheme.error else StatusSuccess
                    )
                    Text(
                        formatWorkbenchTime(item.recordedAtMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        androidx.compose.ui.res.stringResource(
                            R.string.workbench_mcp_test_duration,
                            item.durationMs
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun McpTestResultView(state: McpToolTestState) {
    if (state.running) return
    if (state.error != null || state.resultText != null) {
        Surface(
            shape = AppShapes.Small,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Pill(
                        androidx.compose.ui.res.stringResource(
                            if (state.isError == true) R.string.workbench_mcp_test_failed
                            else R.string.workbench_mcp_test_success
                        ),
                        if (state.isError == true) MaterialTheme.colorScheme.error else StatusSuccess
                    )
                    state.durationMs?.let { duration ->
                        Text(
                            androidx.compose.ui.res.stringResource(
                                R.string.workbench_mcp_test_duration,
                                duration
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                state.error?.let { error ->
                    SelectionContainer {
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                state.structuredContent?.takeIf(String::isNotBlank)?.let { structured ->
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_mcp_test_structured),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(
                            structured,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                state.resultText?.takeIf(String::isNotBlank)?.let { text ->
                    SelectionContainer {
                        Text(
                            text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

private data class McpStatus(val label: Int, val color: Color)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubagentRunCard(
    run: SubagentRunRecord,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenSource: () -> Unit
) {
    var expanded by remember(run.id) { mutableStateOf(false) }
    val statusLabel = when (run.status) {
        SubagentRunStatus.RUNNING -> R.string.workbench_subagents_status_running
        SubagentRunStatus.SUCCEEDED -> R.string.workbench_subagents_status_succeeded
        SubagentRunStatus.FAILED -> R.string.workbench_subagents_status_failed
        SubagentRunStatus.CANCELED -> R.string.workbench_subagents_status_canceled
        SubagentRunStatus.BUDGET_EXHAUSTED -> R.string.workbench_subagents_status_budget
    }
    val statusColor = when (run.status) {
        SubagentRunStatus.RUNNING -> MaterialTheme.colorScheme.primary
        SubagentRunStatus.SUCCEEDED -> StatusSuccess
        SubagentRunStatus.FAILED, SubagentRunStatus.BUDGET_EXHAUSTED -> MaterialTheme.colorScheme.error
        SubagentRunStatus.CANCELED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val roleLabel = when (run.role) {
        SubagentRole.RESEARCHER -> R.string.workbench_subagents_role_researcher
        SubagentRole.PLANNER -> R.string.workbench_subagents_role_planner
        SubagentRole.REVIEWER -> R.string.workbench_subagents_role_reviewer
        SubagentRole.CRITIC -> R.string.workbench_subagents_role_critic
        SubagentRole.CODER -> R.string.workbench_subagents_role_coder
    }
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
                    androidx.compose.ui.res.stringResource(roleLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Pill(androidx.compose.ui.res.stringResource(statusLabel), statusColor)
            }
            Text(
                run.task,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            val manualRetryLabel = androidx.compose.ui.res.stringResource(R.string.workbench_subagents_manual_retry)
            val completedAt = run.completedAtMs
            val durationLabel = if (completedAt != null) {
                androidx.compose.ui.res.stringResource(
                    R.string.workbench_subagents_duration,
                    formatSubagentDuration((completedAt - run.startedAtMs).coerceAtLeast(0L))
                )
            } else null
            val meta = buildList {
                run.model?.let(::add)
                if (run.trigger == SubagentRunTrigger.MANUAL_RETRY) {
                    add(manualRetryLabel)
                }
                durationLabel?.let(::add)
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (run.inputTokens != null || run.outputTokens != null) {
                Text(
                    androidx.compose.ui.res.stringResource(
                        R.string.workbench_subagents_tokens,
                        run.inputTokens ?: 0,
                        run.outputTokens ?: 0
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (run.status == SubagentRunStatus.RUNNING) {
                    TextButton(onClick = onCancel) {
                        Text(
                            androidx.compose.ui.res.stringResource(R.string.workbench_subagents_cancel),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    TextButton(onClick = onRetry) {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_subagents_retry))
                    }
                }
                if (run.content != null || run.error != null) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            androidx.compose.ui.res.stringResource(
                                if (expanded) R.string.common_hide else R.string.common_show
                            )
                        )
                    }
                }
                if (run.threadId != null && run.turnId != null) {
                    TextButton(onClick = onOpenSource) {
                        Text(androidx.compose.ui.res.stringResource(R.string.workbench_subagents_open_source))
                    }
                }
            }
            if (expanded) {
                run.error?.takeIf(String::isNotBlank)?.let { error ->
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_subagents_error),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                run.content?.takeIf(String::isNotBlank)?.let { content ->
                    Text(
                        androidx.compose.ui.res.stringResource(R.string.workbench_subagents_result),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = AppShapes.Small,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                content,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatSubagentDuration(durationMs: Long): String =
    if (durationMs < 1_000L) {
        "$durationMs ms"
    } else {
        String.format(Locale.getDefault(), "%.1fs", durationMs / 1000.0)
    }

@Composable
private fun McpServerEditorDialog(
    initial: McpServerRecord?,
    newId: () -> String,
    onDismiss: () -> Unit,
    onSave: (McpServerRecord) -> Unit
) {
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial?.id) { mutableStateOf(initial?.url.orEmpty()) }
    var bearerToken by remember(initial?.id) { mutableStateOf(initial?.bearerToken.orEmpty()) }
    var timeout by remember(initial?.id) { mutableStateOf((initial?.timeoutSeconds ?: 30).toString()) }
    var headers by remember(initial?.id) {
        mutableStateOf(initial?.headers.orEmpty().entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }
    var enabled by remember(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var invalid by remember { mutableStateOf(false) }

    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = androidx.compose.ui.res.stringResource(
            if (initial == null) R.string.workbench_orch_mcp_add
            else R.string.workbench_orch_edit_server
        ),
        confirmLabel = androidx.compose.ui.res.stringResource(R.string.common_save),
        onConfirm = {
            val parsedTimeout = timeout.trim().toIntOrNull()
            val uri = runCatching { java.net.URI(url.trim()) }.getOrNull()
            val parsedHeaders = linkedMapOf<String, String>()
            var headerValid = true
            headers.lines().map(String::trim).filter(String::isNotEmpty).forEach { line ->
                val split = line.indexOf(':')
                if (split <= 0 || split == line.lastIndex) {
                    headerValid = false
                } else {
                    parsedHeaders[line.substring(0, split).trim()] = line.substring(split + 1).trim()
                }
            }
            if (name.isBlank() || uri == null || uri.scheme?.lowercase() !in setOf("http", "https") ||
                uri.host.isNullOrBlank() || parsedTimeout == null || parsedTimeout !in 5..60 || !headerValid
            ) {
                invalid = true
            } else {
                val now = System.currentTimeMillis()
                val base = initial ?: McpServerRecord(
                    id = newId(),
                    name = name.trim(),
                    url = url.trim(),
                    createdAtMs = now,
                    updatedAtMs = now
                )
                onSave(
                    base.copy(
                        name = name.trim(),
                        url = url.trim(),
                        bearerToken = bearerToken.trim().takeIf(String::isNotBlank),
                        headers = parsedHeaders,
                        timeoutSeconds = parsedTimeout,
                        enabled = enabled
                    )
                )
            }
        },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        if (invalid) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_name)) }
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_url)) }
        )
        OutlinedTextField(
            value = bearerToken,
            onValueChange = { bearerToken = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_token)) }
        )
        OutlinedTextField(
            value = timeout,
            onValueChange = { timeout = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_timeout)) }
        )
        OutlinedTextField(
            value = headers,
            onValueChange = { headers = it; invalid = false },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 6,
            label = { Text(androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_headers)) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_orch_mcp_enabled),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingApprovalCard(
    request: UserInteractionRequest,
    onRespond: (String, ToolApprovalDecision) -> Unit
) {
    val capability = request.capability
    val capabilityName = if (capability != null) {
        toolCapabilityName(capability)
    } else {
        request.toolName.orEmpty()
    }
    val reason = if (capability != null) {
        toolCapabilityReason(capability)
    } else {
        request.reason
    }
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                capabilityName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            request.actionSummary?.takeIf(String::isNotBlank)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(reason, style = MaterialTheme.typography.bodySmall)
            Text(
                androidx.compose.ui.res.stringResource(
                    if (request.irreversible) R.string.tool_confirmation_once_only_hint
                    else R.string.tool_confirmation_task_scope_hint
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = {
                    onRespond(request.requestId, ToolApprovalDecision.DENY)
                }) {
                    Text(androidx.compose.ui.res.stringResource(R.string.tool_confirmation_deny))
                }
                Button(
                    onClick = {
                        onRespond(request.requestId, ToolApprovalDecision.ALLOW_ONCE)
                    }
                ) {
                    Text(androidx.compose.ui.res.stringResource(R.string.tool_confirmation_allow_once))
                }
                if (request.approvalScope == ToolApprovalScope.TASK && !request.irreversible) {
                    TextButton(
                        onClick = {
                            onRespond(request.requestId, ToolApprovalDecision.ALLOW_FOR_TASK)
                        }
                    ) {
                        Text(androidx.compose.ui.res.stringResource(R.string.tool_confirmation_allow_task))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalPolicyCard(rule: ToolCapabilityRule) {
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
                    toolCapabilityName(rule.capability),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Pill(
                    text = androidx.compose.ui.res.stringResource(
                        if (rule.approvalScope == ToolApprovalScope.TASK) {
                            R.string.workbench_approvals_scope_task
                        } else {
                            R.string.workbench_approvals_scope_once
                        }
                    ),
                    color = if (rule.approvalScope == ToolApprovalScope.TASK) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
            Text(
                toolCapabilityReason(rule.capability),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                androidx.compose.ui.res.stringResource(R.string.workbench_approvals_tools),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                rule.tools.forEach { tool ->
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                    ) {
                        Text(
                            tool,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NameInputDialog(
    title: String,
    label: String,
    confirmLabel: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmLabel = confirmLabel,
        confirmEnabled = value.isNotBlank(),
        onConfirm = { if (value.isNotBlank()) onConfirm(value.trim()) },
        dismissLabel = androidx.compose.ui.res.stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(label) }
        )
    }
}

@Composable
private fun EmptyWorkbenchState(text: String) {
    Surface(
        shape = AppShapes.Small,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Pill(
    text: String,
    color: Color
) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.13f),
        contentColor = color
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

private fun csv(value: String): List<String> =
    value.split(',').map(String::trim).filter(String::isNotBlank).distinct()

private fun formatWorkbenchTime(timeMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timeMs))

private fun workbenchNoticeText(context: Context, notice: WorkbenchNotice): String {
    val localized = androidx.core.content.ContextCompat.getContextForLanguage(context)
    return when (notice.kind) {
        WorkbenchNoticeKind.SAVED -> localized.getString(R.string.workbench_saved)
        WorkbenchNoticeKind.SNAPSHOT_CREATED -> localized.getString(R.string.workbench_snapshot_created)
        WorkbenchNoticeKind.REVISION_RESTORED -> localized.getString(R.string.workbench_restored)
        WorkbenchNoticeKind.FILE_DELETED -> localized.getString(R.string.workbench_file_deleted)
        WorkbenchNoticeKind.KNOWLEDGE_SAVED -> localized.getString(R.string.workbench_knowledge_saved)
        WorkbenchNoticeKind.VOICE_CONTACTS_IMPORTED ->
            localized.getString(R.string.voice_contacts_imported)
        WorkbenchNoticeKind.VOICE_CONTACTS_CLEARED ->
            localized.getString(R.string.voice_contacts_cleared)
        WorkbenchNoticeKind.VOICE_CONTACTS_ERROR -> localized.getString(
            R.string.voice_contacts_import_failed,
            localized.getString(voiceContactErrorResource(notice.detail))
        )
        WorkbenchNoticeKind.MCP_SAVED -> localized.getString(R.string.workbench_notice_mcp_saved)
        WorkbenchNoticeKind.MCP_DISCOVERED -> localized.getString(R.string.workbench_notice_mcp_discovered)
        WorkbenchNoticeKind.SUBAGENT_RETRIED -> localized.getString(R.string.workbench_notice_subagent_retried)
        WorkbenchNoticeKind.SUBAGENT_CANCELED -> localized.getString(R.string.workbench_notice_subagent_canceled)
        WorkbenchNoticeKind.EVALUATION_SAVED -> localized.getString(R.string.workbench_evaluation_saved)
        WorkbenchNoticeKind.EVALUATION_REMOVED -> localized.getString(R.string.workbench_evaluation_removed)
        WorkbenchNoticeKind.BASELINE_ACCEPTED -> localized.getString(R.string.workbench_baseline_accepted)
        WorkbenchNoticeKind.PRIVACY_POLICY_SAVED -> localized.getString(R.string.workbench_notice_privacy_saved)
        WorkbenchNoticeKind.PRIVACY_POLICY_REMOVED -> localized.getString(R.string.workbench_notice_privacy_removed)
        WorkbenchNoticeKind.REMOTE_WORKER_SAVED -> localized.getString(R.string.workbench_notice_remote_saved)
        WorkbenchNoticeKind.REMOTE_WORKER_REMOVED -> localized.getString(R.string.workbench_notice_remote_removed)
        WorkbenchNoticeKind.CONFLICT -> localized.getString(
            R.string.workbench_conflict,
            notice.detail.orEmpty()
        )
        WorkbenchNoticeKind.ERROR -> localized.getString(
            R.string.workbench_operation_failed,
            notice.detail ?: localized.getString(R.string.workbench_operation_failed_generic)
        )
    }
}

@androidx.annotation.StringRes
private fun voiceContactErrorResource(code: String?): Int = when (code?.lowercase()) {
    "empty", "empty_contacts" -> R.string.voice_contacts_error_empty
    "too_large" -> R.string.voice_contacts_error_too_large
    "invalid_json" -> R.string.voice_contacts_error_invalid_json
    "unsupported_schema" -> R.string.voice_contacts_error_unsupported_schema
    "missing_contacts" -> R.string.voice_contacts_error_missing_contacts
    "too_many_contacts" -> R.string.voice_contacts_error_too_many_contacts
    "invalid_contact" -> R.string.voice_contacts_error_invalid_contact
    "duplicate_id" -> R.string.voice_contacts_error_duplicate_id
    "read_failed" -> R.string.voice_contacts_error_read_failed
    else -> R.string.voice_contacts_error_unknown
}
