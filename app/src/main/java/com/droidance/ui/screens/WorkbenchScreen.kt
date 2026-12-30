// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import android.content.Context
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
import com.droidance.ui.components.DroidanceDialog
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
    viewModel: WorkbenchViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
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
                    WorkbenchTab.CODE -> CodeWorkbenchTab(state.code, viewModel)
                    WorkbenchTab.KNOWLEDGE -> KnowledgeWorkbenchTab(state, viewModel, onOpenConversation)
                    WorkbenchTab.EVALUATION -> EvaluationWorkbenchTab(state, viewModel)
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
        R.string.workbench_tab_code,
        R.string.workbench_tab_knowledge,
        R.string.workbench_tab_eval,
        R.string.workbench_tab_approvals
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        WorkbenchTab.entries.forEachIndexed { index, tab ->
            SegmentedButton(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = WorkbenchTab.entries.size)
            ) {
                Text(
                    androidx.compose.ui.res.stringResource(labels[index]),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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
    var editorOpen by remember { mutableStateOf(false) }
    var editingCase by remember { mutableStateOf<EvaluationCaseDefinition?>(null) }
    var deleteCase by remember { mutableStateOf<EvaluationCaseDefinition?>(null) }
    val latestByCase = remember(state.evaluations.results) {
        state.evaluations.results.groupBy { it.caseId }.mapValues { it.value.lastOrNull() }
    }
    val caseNames = remember(state.evaluations.cases) {
        state.evaluations.cases.associate { it.id to it.name }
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
                    onDelete = { deleteCase = evaluationCase }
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
    onDelete: () -> Unit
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
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_approvals_section_approvals))
            }
            SegmentedButton(
                selected = section == 1,
                onClick = { section = 1 },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) {
                Text(androidx.compose.ui.res.stringResource(R.string.workbench_approvals_section_orchestration))
            }
        }
        if (section == 0) ApprovalPolicyContent(state, viewModel)
        else OrchestrationWorkbenchContent(state, viewModel, onOpenConversation)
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
private fun OrchestrationWorkbenchContent(
    state: WorkbenchUiState,
    viewModel: WorkbenchViewModel,
    onOpenConversation: (String, String?) -> Unit
) {
    var editorOpen by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerRecord?>(null) }
    var deleteServer by remember { mutableStateOf<McpServerRecord?>(null) }
    var testServerId by remember { mutableStateOf<String?>(null) }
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
        WorkbenchNoticeKind.MCP_SAVED -> localized.getString(R.string.workbench_notice_mcp_saved)
        WorkbenchNoticeKind.MCP_DISCOVERED -> localized.getString(R.string.workbench_notice_mcp_discovered)
        WorkbenchNoticeKind.SUBAGENT_RETRIED -> localized.getString(R.string.workbench_notice_subagent_retried)
        WorkbenchNoticeKind.SUBAGENT_CANCELED -> localized.getString(R.string.workbench_notice_subagent_canceled)
        WorkbenchNoticeKind.EVALUATION_SAVED -> localized.getString(R.string.workbench_evaluation_saved)
        WorkbenchNoticeKind.EVALUATION_REMOVED -> localized.getString(R.string.workbench_evaluation_removed)
        WorkbenchNoticeKind.BASELINE_ACCEPTED -> localized.getString(R.string.workbench_baseline_accepted)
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
