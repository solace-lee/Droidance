// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.RadioButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidance.R
import com.droidance.voice.LocalModel
import com.droidance.voice.VoiceSettings
import com.droidance.voice.WakeCalibrationAdvice
import com.droidance.voice.WakeCalibrationPhase
import com.droidance.voice.WakeWordIssue
import com.droidance.voice.WakeWordModelFiles
import com.droidance.voice.WakeWordFeedbackPreview
import com.droidance.voice.WakeSendMode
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
    var phrases by remember {
        mutableStateOf(initial.allPhrases.ifEmpty { listOf(initial.phrase) })
    }
    var sensitivity by remember { mutableFloatStateOf(initial.sensitivity) }
    var issue by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var pendingEnable by remember { mutableStateOf(false) }
    var soundFeedback by remember { mutableStateOf(initial.soundFeedback) }
    var hapticFeedback by remember { mutableStateOf(initial.hapticFeedback) }
    var captionsEnabled by remember { mutableStateOf(initial.captionsEnabled) }
    var sendMode by remember { mutableStateOf(initial.sendMode) }
    var continuousConversation by remember { mutableStateOf(initial.continuousConversation) }
    var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(app)) }
    val running by WakeWordService.running
    val calibrationState by WakeWordService.calibration.collectAsStateWithLifecycle()
    val calibrationActive = calibrationState?.active == true

    fun hasPermission() = ContextCompat.checkSelfPermission(
        app,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun saveFeedbackPreferences() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val saved = WakeWordSettingsStore.read(app)
                WakeWordSettingsStore.save(
                    app,
                    saved.copy(
                        soundFeedback = soundFeedback,
                        hapticFeedback = hapticFeedback,
                        captionsEnabled = captionsEnabled,
                        sendMode = sendMode,
                        continuousConversation = continuousConversation
                    )
                )
            }
        }
    }

    fun startCalibrationNow() {
        val phrase = WakeWordSettings.normalizePhrase(phrases.firstOrNull().orEmpty())
        if (phrase.isBlank()) {
            issue = R.string.wake_word_error_empty
            return
        }
        if (!hasPermission()) {
            issue = R.string.wake_word_permission_missing
            return
        }
        issue = 0
        WakeWordService.startCalibration(app, phrase, sensitivity)
    }

    fun applyAndStart(sensitivityOverride: Float? = null, enableAfter: Boolean = true) {
        if (busy) return
        issue = 0
        busy = true
        val nextPhrases = phrases
            .map(WakeWordSettings::normalizePhrase)
            .filter(String::isNotBlank)
            .distinct()
            .take(WakeWordSettings.MAX_WAKE_PHRASES)
        if (nextPhrases.isEmpty()) {
            busy = false
            issue = R.string.wake_word_error_empty
            return
        }
        val targetSensitivity = (sensitivityOverride ?: sensitivity)
            .coerceIn(WakeWordSettings.MIN_SENSITIVITY, WakeWordSettings.MAX_SENSITIVITY)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    nextPhrases.forEach { WakeWordModelFiles.encode(app, it) }
                    WakeWordSettingsStore.save(
                        app,
                        WakeWordSettings(
                            enabled = enableAfter,
                            phrase = nextPhrases.first(),
                            sensitivity = targetSensitivity,
                            soundFeedback = soundFeedback,
                            hapticFeedback = hapticFeedback,
                            captionsEnabled = captionsEnabled,
                            sendMode = sendMode,
                            extraPhrases = nextPhrases.drop(1),
                            continuousConversation = continuousConversation
                        )
                    )
                }
            }
            busy = false
            result.onSuccess {
                phrases = nextPhrases
                sensitivity = targetSensitivity
                if (enableAfter) WakeWordService.start(app)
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
    val overlayPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayAllowed = Settings.canDrawOverlays(app)
    }
    fun requestOverlayPermission() {
        val packageUri = Uri.parse("package:${app.packageName}")
        val overlayIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        runCatching { overlayPermission.launch(overlayIntent) }.onFailure {
            runCatching {
                overlayPermission.launch(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                )
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assistantRole = roleManager?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        }
        overlayAllowed = Settings.canDrawOverlays(app)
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
            phrases.forEachIndexed { index, value ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { updated ->
                            phrases = phrases.toMutableList().also {
                                it[index] = updated.take(WakeWordSettings.MAX_CHARS)
                            }
                            issue = 0
                        },
                        modifier = Modifier.weight(1f),
                        label = {
                            Text(
                                if (index == 0) stringResource(R.string.wake_word_phrase_label)
                                else stringResource(R.string.wake_word_phrase_backup_label, index)
                            )
                        },
                        placeholder = {
                            Text(
                                stringResource(
                                    if (index == 0) R.string.wake_word_phrase_hint
                                    else R.string.wake_word_phrase_backup_hint
                                )
                            )
                        },
                        singleLine = true,
                        isError = issue != 0 && index == 0
                    )
                    if (phrases.size > 1) {
                        TextButton(onClick = {
                            phrases = phrases.filterIndexed { i, _ -> i != index }
                                .ifEmpty { listOf("") }
                            issue = 0
                        }) {
                            Text(stringResource(R.string.common_delete))
                        }
                    }
                }
            }
            if (phrases.size < WakeWordSettings.MAX_WAKE_PHRASES) {
                TextButton(
                    onClick = {
                        phrases = phrases + ""
                        issue = 0
                    },
                    enabled = !calibrationActive
                ) {
                    Text(stringResource(R.string.wake_word_add_phrase))
                }
            }
            Text(
                stringResource(
                    issue.takeIf { it != 0 } ?: R.string.wake_word_phrase_help
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (issue != 0) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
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
                    enabled = !busy && !calibrationActive,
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
                        enabled = !busy && !calibrationActive
                    ) {
                        Text(stringResource(R.string.wake_word_stop))
                    }
                }
            }
        }
        SettingsInsetDivider()
        Text(
            stringResource(R.string.wake_word_feedback_title),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp)
        )
        SettingsSwitchItem(
            title = stringResource(R.string.wake_word_feedback_sound),
            subtitle = stringResource(R.string.wake_word_feedback_sound_detail),
            checked = soundFeedback,
            onToggle = {
                soundFeedback = !soundFeedback
                saveFeedbackPreferences()
            }
        )
        SettingsInsetDivider()
        SettingsSwitchItem(
            title = stringResource(R.string.wake_word_feedback_vibrate),
            subtitle = stringResource(R.string.wake_word_feedback_vibrate_detail),
            checked = hapticFeedback,
            onToggle = {
                hapticFeedback = !hapticFeedback
                saveFeedbackPreferences()
            }
        )
        SettingsInsetDivider()
        SettingsSwitchItem(
            title = stringResource(R.string.wake_word_feedback_captions),
            subtitle = stringResource(R.string.wake_word_feedback_captions_detail),
            checked = captionsEnabled,
            onToggle = {
                captionsEnabled = !captionsEnabled
                saveFeedbackPreferences()
            }
        )
        if (captionsEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(
                        if (overlayAllowed) R.string.wake_word_overlay_permission_granted
                        else R.string.wake_word_overlay_permission_missing
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overlayAllowed) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                if (!overlayAllowed) {
                    TextButton(onClick = ::requestOverlayPermission) {
                        Text(stringResource(R.string.wake_word_overlay_permission_grant))
                    }
                }
            }
        }
        SettingsInsetDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                stringResource(R.string.wake_word_send_mode),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                stringResource(R.string.wake_word_send_mode_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            WakeSendMode.entries.forEach { option ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        sendMode = option
                        saveFeedbackPreferences()
                    }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RadioButton(
                        selected = sendMode == option,
                        onClick = {
                            sendMode = option
                            saveFeedbackPreferences()
                        }
                    )
                    Text(
                        stringResource(
                            when (option) {
                                WakeSendMode.AUTO -> R.string.wake_word_send_auto
                                WakeSendMode.CONFIRM -> R.string.wake_word_send_confirm
                                WakeSendMode.MANUAL -> R.string.wake_word_send_manual
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { WakeWordFeedbackPreview.play(app) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.wake_word_test_feedback))
            }
        }
        SettingsInsetDivider()
        SettingsSwitchItem(
            title = stringResource(R.string.wake_word_continuous_title),
            subtitle = stringResource(R.string.wake_word_continuous_detail),
            checked = continuousConversation,
            onToggle = {
                continuousConversation = !continuousConversation
                saveFeedbackPreferences()
            }
        )
        SettingsInsetDivider()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                stringResource(R.string.wake_word_calibration_title),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                stringResource(R.string.wake_word_calibration_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val calibration = calibrationState
            if (calibration != null) {
                when (calibration.phase) {
                    WakeCalibrationPhase.PREPARING -> Text(
                        stringResource(R.string.wake_word_calibration_preparing),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    WakeCalibrationPhase.PROMPT, WakeCalibrationPhase.LISTENING -> {
                        val promptText = if (calibration.phase == WakeCalibrationPhase.PROMPT) {
                            stringResource(
                                R.string.wake_word_calibration_prompt,
                                calibration.trial,
                                calibration.totalTrials,
                                calibration.phrase
                            )
                        } else {
                            stringResource(R.string.wake_word_calibration_listening)
                        }
                        Text(
                            promptText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            stringResource(
                                R.string.wake_word_calibration_counts,
                                calibration.hits,
                                calibration.misses
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    WakeCalibrationPhase.QUIET -> {
                        Text(
                            stringResource(R.string.wake_word_calibration_quiet),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            stringResource(
                                R.string.wake_word_calibration_counts,
                                calibration.hits,
                                calibration.misses
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    WakeCalibrationPhase.FINISHED -> {
                        Text(
                            stringResource(
                                R.string.wake_word_calibration_result,
                                calibration.hits,
                                calibration.totalTrials,
                                calibration.misses,
                                calibration.falseWakes
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        val adviceRes = when (calibration.advice) {
                            WakeCalibrationAdvice.KEEP -> R.string.wake_word_calibration_advice_keep
                            WakeCalibrationAdvice.RAISE_SMALL -> R.string.wake_word_calibration_advice_raise_small
                            WakeCalibrationAdvice.RAISE_LARGE -> R.string.wake_word_calibration_advice_raise_large
                            WakeCalibrationAdvice.LOWER_SMALL -> R.string.wake_word_calibration_advice_lower_small
                            WakeCalibrationAdvice.MIXED -> R.string.wake_word_calibration_advice_mixed
                            null -> R.string.wake_word_calibration_advice_keep
                        }
                        Text(
                            stringResource(adviceRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val recommended = calibration.recommendedSensitivity
                        if (recommended != null &&
                            kotlin.math.abs(recommended - sensitivity) > 0.01f
                        ) {
                            val percent = ((recommended - WakeWordSettings.MIN_SENSITIVITY) /
                                (WakeWordSettings.MAX_SENSITIVITY - WakeWordSettings.MIN_SENSITIVITY) *
                                100f).roundToInt().coerceIn(0, 100)
                            Button(
                                onClick = {
                                    sensitivity = recommended
                                    applyAndStart(
                                        sensitivityOverride = recommended,
                                        enableAfter = WakeWordSettingsStore.read(app).enabled
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    stringResource(
                                        R.string.wake_word_calibration_apply,
                                        percent
                                    )
                                )
                            }
                        }
                    }
                    WakeCalibrationPhase.CANCELLED -> Text(
                        stringResource(R.string.wake_word_calibration_cancelled),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    WakeCalibrationPhase.ERROR -> Text(
                        stringResource(R.string.wake_word_calibration_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            if (calibrationActive) {
                OutlinedButton(
                    onClick = { WakeWordService.stopCalibration(app) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.wake_word_calibration_stop))
                }
            } else {
                Button(
                    onClick = ::startCalibrationNow,
                    enabled = hasPermission() && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (calibration?.phase == WakeCalibrationPhase.FINISHED) {
                                R.string.wake_word_calibration_retry
                            } else {
                                R.string.wake_word_calibration_start
                            }
                        )
                    )
                }
                if (!hasPermission()) {
                    Text(
                        stringResource(R.string.wake_word_permission_missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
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
