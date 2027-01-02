// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import com.droidance.ui.components.droidanceFieldColors
import androidx.activity.compose.BackHandler
import com.droidance.ui.components.DroidanceDialog

import com.droidance.ui.icons.DroidanceIcons
import com.droidance.ui.theme.AppShapes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.droidance.R
import com.droidance.core.knowledge.memory.MemoryDisplaySaveResult
import com.droidance.core.knowledge.memory.PersonalMemoryItem
import com.droidance.core.knowledge.memory.PersonalMemoryScope
import com.droidance.ui.viewmodel.PersonalMemoryEditError
import com.droidance.ui.viewmodel.MemoryViewModel
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryScreen(
    onNavigateBack: () -> Unit,
    onOpenExecutionPreferences: () -> Unit,
    viewModel: MemoryViewModel = hiltViewModel()
) {
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val longTermMemory by viewModel.longTermMemory.collectAsStateWithLifecycle()
    val isEditingUserProfile by viewModel.isEditingUserProfile.collectAsStateWithLifecycle()
    val editingUserProfileText by viewModel.editingUserProfileText.collectAsStateWithLifecycle()
    val isEditingMemory by viewModel.isEditingMemory.collectAsStateWithLifecycle()
    val editingMemoryText by viewModel.editingMemoryText.collectAsStateWithLifecycle()
    val memoryDisplaySaveResult by viewModel.memoryDisplaySaveResult.collectAsStateWithLifecycle()
    val personalMemories by viewModel.personalMemories.collectAsStateWithLifecycle()
    val personalMemoryError by viewModel.personalMemoryError.collectAsStateWithLifecycle()
    var editingPersonalMemory by remember { mutableStateOf<PersonalMemoryItem?>(null) }
    var addingPersonalMemory by remember { mutableStateOf(false) }
    var deletingPersonalMemory by remember { mutableStateOf<PersonalMemoryItem?>(null) }
    val editErrorText = memoryDisplaySaveResult?.let { result ->
        stringResource(
            if (result == MemoryDisplaySaveResult.STALE) {
                R.string.memory_edit_stale
            } else {
                R.string.memory_edit_ambiguous
            }
        )
    }

    if (isEditingUserProfile) {
        FullScreenEditor(
            title = stringResource(R.string.memory_about_you),
            fileName = stringResource(R.string.memory_profile_document),
            text = editingUserProfileText,
            onTextChanged = viewModel::onUserProfileTextChanged,
            onSave = viewModel::saveUserProfile,
            onBack = viewModel::cancelEditUserProfile,
            errorText = editErrorText
        )
        return
    }

    if (isEditingMemory) {
        FullScreenEditor(
            title = stringResource(R.string.memory_saved_memories),
            fileName = stringResource(R.string.memory_long_term_document),
            text = editingMemoryText,
            onTextChanged = viewModel::onMemoryTextChanged,
            onSave = viewModel::saveMemory,
            onBack = viewModel::cancelEditMemory,
            errorText = editErrorText
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(DroidanceIcons.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                title = {
                    Text(
                        stringResource(R.string.settings_preferences_memory),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp),
        ) {
            item {
                SettingsCardGroup {
                    SettingsNavItem(
                        title = stringResource(R.string.assistant_custom_instructions),
                        subtitle = stringResource(
                            R.string.memory_document_summary,
                            stringResource(R.string.memory_soul_document),
                            stringResource(R.string.assistant_custom_instructions_subtitle)
                        ),
                        onClick = onOpenExecutionPreferences
                    )
                    SettingsInsetDivider()
                    SettingsNavItem(
                        title = stringResource(R.string.memory_about_you),
                        subtitle = stringResource(
                            R.string.memory_document_summary,
                            stringResource(R.string.memory_profile_document),
                            userProfile.toSettingsPreview(stringResource(R.string.memory_about_you_empty))
                        ),
                        onClick = viewModel::startEditUserProfile
                    )
                    SettingsInsetDivider()
                    SettingsNavItem(
                        title = stringResource(R.string.memory_saved_memories),
                        subtitle = stringResource(
                            R.string.memory_document_summary,
                            stringResource(R.string.memory_long_term_document),
                            longTermMemory.toSettingsPreview(stringResource(R.string.memory_saved_memories_empty))
                        ),
                        onClick = viewModel::startEditMemory
                    )
                }
            }
            item {
                SettingsCardGroup {
                    PersonalMemorySection(
                        items = personalMemories,
                        onAdd = {
                            viewModel.clearPersonalMemoryError()
                            addingPersonalMemory = true
                        },
                        onEdit = {
                            viewModel.clearPersonalMemoryError()
                            editingPersonalMemory = it
                        },
                        onDelete = { deletingPersonalMemory = it }
                    )
                }
            }
        }
    }

    if (addingPersonalMemory || editingPersonalMemory != null) {
        PersonalMemoryEditorDialog(
            initial = editingPersonalMemory,
            error = personalMemoryError,
            onClearError = viewModel::clearPersonalMemoryError,
            onDismiss = {
                addingPersonalMemory = false
                editingPersonalMemory = null
                viewModel.clearPersonalMemoryError()
            },
            onSave = { id, content, scope, target, expiryDays ->
                viewModel.savePersonalMemory(id, content, scope, target, expiryDays) {
                    addingPersonalMemory = false
                    editingPersonalMemory = null
                }
            }
        )
    }
    deletingPersonalMemory?.let { item ->
        DroidanceDialog(
            onDismissRequest = { deletingPersonalMemory = null },
            title = stringResource(R.string.memory_personal_delete_title),
            text = stringResource(R.string.memory_personal_delete_body, item.content.take(80)),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                viewModel.deletePersonalMemory(item.id)
                deletingPersonalMemory = null
            },
            dismissLabel = stringResource(R.string.common_cancel)
        )
    }
}

@Composable
private fun PersonalMemorySection(
    items: List<PersonalMemoryItem>,
    onAdd: () -> Unit,
    onEdit: (PersonalMemoryItem) -> Unit,
    onDelete: (PersonalMemoryItem) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.memory_personal_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(R.string.memory_personal_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onAdd) {
                Icon(DroidanceIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.memory_personal_add))
            }
        }
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.memory_personal_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        } else {
            items.forEachIndexed { index, item ->
                if (index > 0) SettingsInsetDivider(startIndent = 16.dp)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(item.content, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            personalMemoryMeta(item),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onEdit(item) }) {
                        Icon(DroidanceIcons.Sliders, stringResource(R.string.common_edit), Modifier.size(18.dp))
                    }
                    IconButton(onClick = { onDelete(item) }) {
                        Icon(
                            DroidanceIcons.Trash,
                            stringResource(R.string.common_delete),
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun personalMemoryMeta(item: PersonalMemoryItem): String {
    val scope = when (item.scope) {
        PersonalMemoryScope.GLOBAL -> stringResource(R.string.memory_personal_scope_global)
        PersonalMemoryScope.CONTACT -> stringResource(R.string.memory_personal_scope_contact)
        PersonalMemoryScope.APP -> stringResource(R.string.memory_personal_scope_app)
    }
    val target = item.target.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
    val expiry = item.expiresAtMs?.let {
        " · " + stringResource(R.string.memory_personal_expires, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it)))
    }.orEmpty()
    return scope + target + expiry
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonalMemoryEditorDialog(
    initial: PersonalMemoryItem?,
    error: PersonalMemoryEditError?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (String?, String, PersonalMemoryScope, String, Int) -> Unit
) {
    var content by remember(initial) { mutableStateOf(initial?.content.orEmpty()) }
    var scope by remember(initial) { mutableStateOf(initial?.scope ?: PersonalMemoryScope.GLOBAL) }
    var target by remember(initial) { mutableStateOf(initial?.target.orEmpty()) }
    val initialDays = remember(initial) {
        initial?.expiresAtMs?.let { expiry ->
            ((expiry - System.currentTimeMillis() + 86_399_999L) / 86_400_000L).toInt().coerceIn(1, 3650)
        } ?: 0
    }
    var expiryDays by remember(initial) { mutableStateOf(initialDays) }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initial == null) R.string.memory_personal_add_title else R.string.memory_personal_edit_title
        ),
        confirmLabel = stringResource(R.string.common_save),
        confirmEnabled = content.trim().length >= 2 &&
            (scope == PersonalMemoryScope.GLOBAL || target.trim().isNotBlank()),
        onConfirm = { onSave(initial?.id, content, scope, target, expiryDays) },
        dismissLabel = stringResource(R.string.common_cancel)
    ) {
        OutlinedTextField(
            value = content,
            onValueChange = { content = it.take(500); onClearError() },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.memory_personal_content)) },
            minLines = 2,
            maxLines = 5,
            shape = AppShapes.Control,
            colors = droidanceFieldColors()
        )
        Text(stringResource(R.string.memory_personal_scope_label), style = MaterialTheme.typography.labelLarge)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            PersonalMemoryScope.entries.forEach { value ->
                FilterChip(
                    selected = scope == value,
                    onClick = { scope = value; onClearError() },
                    label = {
                        Text(stringResource(when (value) {
                            PersonalMemoryScope.GLOBAL -> R.string.memory_personal_scope_global
                            PersonalMemoryScope.CONTACT -> R.string.memory_personal_scope_contact
                            PersonalMemoryScope.APP -> R.string.memory_personal_scope_app
                        }))
                    }
                )
            }
        }
        if (scope != PersonalMemoryScope.GLOBAL) {
            OutlinedTextField(
                value = target,
                onValueChange = { target = it.take(120); onClearError() },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(stringResource(
                        if (scope == PersonalMemoryScope.CONTACT) R.string.memory_personal_target_contact
                        else R.string.memory_personal_target_app
                    ))
                },
                singleLine = true,
                shape = AppShapes.Control,
                colors = droidanceFieldColors()
            )
        }
        Text(stringResource(R.string.memory_personal_expiry_label), style = MaterialTheme.typography.labelLarge)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(0, 1, 7, 30, 90).forEach { days ->
                FilterChip(
                    selected = expiryDays == days,
                    onClick = { expiryDays = days },
                    label = {
                        Text(
                            if (days == 0) stringResource(R.string.memory_personal_expiry_never)
                            else stringResource(R.string.memory_personal_expiry_days, days)
                        )
                    }
                )
            }
        }
        if (error != null) {
            Text(
                stringResource(when (error) {
                    PersonalMemoryEditError.SENSITIVE_REJECTED -> R.string.memory_personal_sensitive
                    PersonalMemoryEditError.CONTENT_TOO_SHORT -> R.string.memory_personal_too_short
                    PersonalMemoryEditError.TARGET_REQUIRED -> R.string.memory_personal_target_required
                    PersonalMemoryEditError.SAVE_FAILED -> R.string.memory_personal_save_failed
                }),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun String.toSettingsPreview(emptyLabel: String): String =
    lineSequence()
        .map { it.trim() }
        .filterNot { it.startsWith("#") || it.startsWith("<!--") }
        .map { it.trimStart('-', '*').trim() }
        .firstOrNull { it.isNotBlank() }
        ?.take(56)
        ?: emptyLabel

// ====== 全屏编辑器 ======

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullScreenEditor(
    title: String,
    fileName: String,
    text: String,
    onTextChanged: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    errorText: String? = null
) {
    val initialText = remember { text }
    var discard by remember { mutableStateOf(false) }
    val close = { if (text != initialText) discard = true else onBack() }
    BackHandler(onBack = close)
    if (discard) DroidanceDialog(onDismissRequest = { discard = false },
        title = stringResource(R.string.form_unsaved_title), text = stringResource(R.string.form_unsaved_body),
        confirmLabel = stringResource(R.string.form_discard), destructive = true,
        onConfirm = { discard = false; onBack() }, dismissLabel = stringResource(R.string.form_keep_editing))
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(DroidanceIcons.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                title = {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    TextButton(onClick = onSave) {
                        Text(stringResource(R.string.common_save), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { paddingValues ->
        Column(Modifier.fillMaxSize().padding(paddingValues).imePadding().padding(16.dp)) {
            Text(
                fileName,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            OutlinedTextField(
                value = text,
                onValueChange = onTextChanged,
                modifier = Modifier.fillMaxWidth().weight(1f),
                textStyle = MaterialTheme.typography.bodyLarge,
                isError = errorText != null,
                supportingText = errorText?.let { message -> { Text(message) } },
                colors = droidanceFieldColors(),
                shape = AppShapes.Control
            )
        }
    }
}
