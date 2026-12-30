// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.droidance.R
import com.droidance.voice.LocalModel
import com.droidance.voice.VoiceSettings
import com.droidance.voice.WakeWordIssue
import com.droidance.voice.WakeWordModelFiles
import com.droidance.voice.WakeWordService
import com.droidance.voice.WakeWordSettings
import com.droidance.voice.WakeWordSettingsStore
import com.droidance.voice.WakeWordValidationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WakeWordSettingsSection() {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val initial = remember { WakeWordSettingsStore.read(app) }
    var phrase by remember { mutableStateOf(initial.phrase) }
    var sensitivity by remember { mutableFloatStateOf(initial.sensitivity) }
    var issue by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var pendingEnable by remember { mutableStateOf(false) }
    val running by WakeWordService.running

    fun hasPermission() = ContextCompat.checkSelfPermission(
        app,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun applyAndStart() {
        if (busy) return
        issue = 0
        busy = true
        val nextPhrase = WakeWordSettings.normalizePhrase(phrase)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    WakeWordModelFiles.encode(app, nextPhrase)
                    WakeWordSettingsStore.save(
                        app,
                        WakeWordSettings(
                            enabled = true,
                            phrase = nextPhrase,
                            sensitivity = sensitivity
                        )
                    )
                }
            }
            busy = false
            result.onSuccess {
                phrase = nextPhrase
                WakeWordService.start(app)
            }.onFailure { error ->
                issue = if (error is WakeWordValidationException) error.issue.messageRes()
                else R.string.wake_word_model_error
            }
        }
    }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val wanted = pendingEnable
        pendingEnable = false
        if (granted && wanted) applyAndStart()
        else if (!granted) issue = R.string.wake_word_permission_missing
    }

    fun toggle() {
        if (running) {
            WakeWordService.stop(app)
            return
        }
        if (!hasPermission()) {
            pendingEnable = true
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        applyAndStart()
    }

    val roleManager = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            app.getSystemService(RoleManager::class.java)
        } else null
    }
    var assistantRole by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        )
    }
    val roleRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assistantRole = roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assistantRole = roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        }
    }

    Text(
        stringResource(R.string.wake_word_title),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp)
    )
    SettingsCardGroup {
        SettingsSwitchItem(
            title = stringResource(R.string.wake_word_title),
            subtitle = stringResource(
                if (running) R.string.wake_word_status_running
                else R.string.wake_word_status_off
            ),
            checked = running,
            onToggle = ::toggle
        )
        SettingsInsetDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = phrase,
                onValueChange = {
                    phrase = it.take(WakeWordSettings.MAX_CHARS)
                    issue = 0
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.wake_word_phrase_label)) },
                placeholder = { Text(stringResource(R.string.wake_word_phrase_hint)) },
                singleLine = true,
                isError = issue != 0,
                supportingText = {
                    Text(
                        stringResource(
                            issue.takeIf { it != 0 } ?: R.string.wake_word_phrase_help
                        )
                    )
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    stringResource(R.string.wake_word_sensitivity),
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = sensitivity,
                    onValueChange = {
                        sensitivity = it
                        issue = 0
                    },
                    modifier = Modifier.weight(1f),
                    valueRange = WakeWordSettings.MIN_SENSITIVITY..WakeWordSettings.MAX_SENSITIVITY,
                    steps = 7
                )
                Text(
                    stringResource(
                        R.string.wake_word_sensitivity_value,
                        ((sensitivity - WakeWordSettings.MIN_SENSITIVITY) /
                            (WakeWordSettings.MAX_SENSITIVITY - WakeWordSettings.MIN_SENSITIVITY) *
                            100f).roundToInt().coerceIn(0, 100)
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (hasPermission()) applyAndStart()
                        else {
                            pendingEnable = true
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        stringResource(
                            if (running) R.string.wake_word_apply
                            else R.string.wake_word_save_enable
                        )
                    )
                }
                if (running) {
                    OutlinedButton(
                        onClick = { WakeWordService.stop(app) },
                        enabled = !busy
                    ) {
                        Text(stringResource(R.string.wake_word_stop))
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            roleManager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
        ) {
            SettingsInsetDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.wake_word_assistant_title),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        stringResource(
                            if (assistantRole) R.string.wake_word_assistant_granted
                            else R.string.wake_word_assistant_detail
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!assistantRole) {
                    TextButton(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            roleManager?.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                                ?.let(roleRequest::launch)
                        }
                    }) {
                        Text(stringResource(R.string.wake_word_assistant_request))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(R.string.wake_word_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp)
    )
}

private fun WakeWordIssue.messageRes(): Int = when (this) {
    WakeWordIssue.EMPTY -> R.string.wake_word_error_empty
    WakeWordIssue.TOO_SHORT -> R.string.wake_word_error_too_short
    WakeWordIssue.TOO_LONG -> R.string.wake_word_error_too_long
    WakeWordIssue.UNSUPPORTED_CHARACTER -> R.string.wake_word_error_character
    WakeWordIssue.UNKNOWN_ENGLISH_WORD -> R.string.wake_word_error_english
    WakeWordIssue.UNSUPPORTED_SOUND -> R.string.wake_word_error_sound
}
