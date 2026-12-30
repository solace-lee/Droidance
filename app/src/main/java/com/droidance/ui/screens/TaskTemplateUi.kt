// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidance.R
import com.droidance.core.agent.templates.TaskTemplate
import com.droidance.core.agent.templates.TaskTemplateParameter
import com.droidance.core.agent.templates.TaskTemplateReducer
import com.droidance.ui.components.DroidanceDialog
import com.droidance.ui.icons.DroidanceIcons
import java.util.UUID

@Composable
internal fun QuickStartBar(
    templates: List<TaskTemplate>,
    recentPrompts: List<String>,
    onRunTemplate: (TaskTemplate) -> Unit,
    onRunRecent: (String) -> Unit,
    onManage: () -> Unit
) {
    val ordered = remember(templates) { TaskTemplateReducer.ordered(templates, limit = 6) }
    val recent = remember(recentPrompts) { recentPrompts.take(2) }
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(ordered, key = { "template:${it.id}" }) { template ->
            AssistChip(
                onClick = { onRunTemplate(template) },
                label = {
                    Text(
                        template.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        if (template.pinned) DroidanceIcons.Sparkles else DroidanceIcons.FileText,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                }
            )
        }
        items(recent, key = { "recent:$it" }) { prompt ->
            AssistChip(
                onClick = { onRunRecent(prompt) },
                label = {
                    Text(
                        stringResource(
                            R.string.template_recent_label,
                            prompt.replace(Regex("\\s+"), " ").take(18)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        DroidanceIcons.History,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                }
            )
        }
        if (ordered.isEmpty() && recent.isEmpty()) {
            item(key = "template:create-first") {
                AssistChip(
                    onClick = onManage,
                    label = { Text(stringResource(R.string.template_create_first)) },
                    leadingIcon = {
                        Icon(
                            DroidanceIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                )
            }
        }
        item(key = "template:manage") {
            IconButton(onClick = onManage) {
                Icon(
                    DroidanceIcons.Sliders,
                    contentDescription = stringResource(R.string.template_manage_description),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun TaskTemplateEditorDialog(
    initialPrompt: String? = null,
    initialTemplate: TaskTemplate? = null,
    onDismiss: () -> Unit,
    onSave: (TaskTemplate) -> Unit
) {
    val key = initialTemplate?.id ?: "new:${initialPrompt.hashCode()}"
    var name by remember(key) { mutableStateOf(initialTemplate?.name.orEmpty()) }
    var description by remember(key) { mutableStateOf(initialTemplate?.description.orEmpty()) }
    var prompt by remember(key) {
        mutableStateOf(initialTemplate?.promptTemplate ?: initialPrompt.orEmpty())
    }
    var pinned by remember(key) { mutableStateOf(initialTemplate?.pinned ?: true) }
    var invalid by remember(key) { mutableStateOf(false) }
    val parameterKeys = remember(prompt) { TaskTemplateReducer.placeholderKeys(prompt) }

    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialTemplate == null) R.string.template_editor_title_new
            else R.string.template_editor_title_edit
        ),
        confirmLabel = stringResource(R.string.common_save),
        onConfirm = {
            if (name.isBlank() || prompt.isBlank()) {
                invalid = true
            } else {
                val now = System.currentTimeMillis()
                val base = initialTemplate ?: TaskTemplate(
                    id = "tpl-${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    name = name.trim(),
                    promptTemplate = prompt.trim(),
                    createdAtMs = now,
                    updatedAtMs = now
                )
                onSave(
                    base.copy(
                        name = name.trim(),
                        description = description.trim(),
                        promptTemplate = prompt.trim(),
                        parameters = parameterKeys.map { parameterKey ->
                            base.parameters.firstOrNull { it.key == parameterKey }
                                ?: TaskTemplateParameter(parameterKey)
                        },
                        pinned = pinned
                    )
                )
            }
        },
        dismissLabel = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        if (invalid) {
            Text(
                stringResource(R.string.template_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(64); invalid = false },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.template_name)) }
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it.take(300) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 3,
            label = { Text(stringResource(R.string.template_description)) }
        )
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it.take(12_000); invalid = false },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            maxLines = 10,
            label = { Text(stringResource(R.string.template_prompt)) },
            supportingText = { Text(stringResource(R.string.template_prompt_hint)) }
        )
        if (parameterKeys.isNotEmpty()) {
            Text(
                stringResource(
                    R.string.template_parameters_preview,
                    parameterKeys.size,
                    parameterKeys.joinToString("、")
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.template_pinned),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = pinned, onCheckedChange = { pinned = it })
        }
    }
}

@Composable
internal fun TaskTemplateParameterDialog(
    template: TaskTemplate,
    onDismiss: () -> Unit,
    onRun: (Map<String, String>) -> Unit
) {
    val values = remember(template.id, template.parameters) {
        mutableStateMapOf<String, String>().apply {
            template.parameters.forEach { put(it.key, it.defaultValue) }
        }
    }
    var missing by remember(template.id) { mutableStateOf<String?>(null) }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = template.name,
        text = template.description.takeIf(String::isNotBlank),
        confirmLabel = stringResource(R.string.template_run),
        onConfirm = {
            val missingParameter = template.parameters.firstOrNull { parameter ->
                parameter.required && values[parameter.key].orEmpty().isBlank()
            }
            if (missingParameter != null) {
                missing = missingParameter.label
            } else {
                onRun(values.toMap())
            }
        },
        dismissLabel = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    ) {
        missing?.let { label ->
            Text(
                stringResource(R.string.template_missing, label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        template.parameters.forEach { parameter ->
            val label = if (parameter.required) {
                stringResource(R.string.template_parameter_required, parameter.label)
            } else {
                stringResource(R.string.template_parameter_optional, parameter.label)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OutlinedTextField(
                    value = values[parameter.key].orEmpty(),
                    onValueChange = {
                        values[parameter.key] = it.take(2_000)
                        missing = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 1,
                    maxLines = 4,
                    label = { Text(label) }
                )
                if (parameter.description.isNotBlank()) {
                    Text(
                        parameter.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun TaskTemplateManagerDialog(
    templates: List<TaskTemplate>,
    onDismiss: () -> Unit,
    onNew: () -> Unit,
    onEdit: (TaskTemplate) -> Unit,
    onTogglePinned: (TaskTemplate) -> Unit,
    onDelete: (TaskTemplate) -> Unit
) {
    var deleteTarget by remember { mutableStateOf<TaskTemplate?>(null) }
    DroidanceDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.template_manager_title),
        confirmLabel = stringResource(R.string.template_new),
        onConfirm = {
            onDismiss()
            onNew()
        },
        dismissLabel = stringResource(R.string.common_close),
        onDismiss = onDismiss
    ) {
        if (templates.isEmpty()) {
            Text(
                stringResource(R.string.template_manager_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            TaskTemplateReducer.ordered(templates, limit = 100).forEach { template ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        template.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        template.promptTemplate.replace(Regex("\\s+"), " ").take(120),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(R.string.template_use_count, template.useCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { onTogglePinned(template) }) {
                            Text(
                                stringResource(
                                    if (template.pinned) R.string.template_unpin
                                    else R.string.template_pin
                                )
                            )
                        }
                        TextButton(onClick = {
                            onDismiss()
                            onEdit(template)
                        }) {
                            Text(stringResource(R.string.common_edit))
                        }
                        TextButton(onClick = { deleteTarget = template }) {
                            Text(
                                stringResource(R.string.common_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
    deleteTarget?.let { target ->
        DroidanceDialog(
            onDismissRequest = { deleteTarget = null },
            title = stringResource(R.string.template_delete_title),
            text = stringResource(R.string.template_delete_body, target.name),
            confirmLabel = stringResource(R.string.common_delete),
            destructive = true,
            onConfirm = {
                deleteTarget = null
                onDelete(target)
            },
            dismissLabel = stringResource(R.string.common_cancel),
            onDismiss = { deleteTarget = null }
        )
    }
}
