// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

import com.droidance.R
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidance.agent.OperationRecorder
import com.droidance.core.agent.device.*
import com.droidance.core.knowledge.agent.device.*
import com.droidance.core.device.agent.device.*
import com.droidance.agent.device.*
import com.droidance.core.device.config.InstalledAppsManager
import com.droidance.core.knowledge.device.DeviceKnowledgeKind
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.core.knowledge.device.DeviceKnowledgeStatus
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject

/** Records facts only; skill authoring is dispatched through the existing conversation Agent. */
@HiltViewModel
class RecorderViewModel @Inject constructor(
    private val skillRules: com.droidance.config.RuleConfigManager,
    private val operationRecorder: OperationRecorder,
    private val installedAppsManager: InstalledAppsManager,
    private val virtualSpaceReadiness: VirtualSpaceReadiness,
    private val virtualSpaceManager: VirtualSpaceManager,
    private val virtualSpaceViewerLauncher: VirtualSpaceViewerLauncher,
    private val knowledgeRepository: LocalDeviceKnowledgeRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {
    val recordingState = operationRecorder.state
    val operations = operationRecorder.operations
    val sessionInfo = operationRecorder.sessionInfo
    val completionNonce = operationRecorder.completionNonce
    private val _preparing = MutableStateFlow(false)
    val preparing: StateFlow<Boolean> = _preparing
    private val _recordingError = MutableStateFlow<UiOperationFailure?>(null)
    val recordingError: StateFlow<UiOperationFailure?> = _recordingError
    private var lastTargetPackage: String = ""
    private var lastTargetVersion: String = ""
    private var lastTargetLabel: String = ""

    fun startDemonstration(
        name: String,
        goal: String,
        appQuery: String,
        callback: (Boolean) -> Unit
    ) {
        if (_preparing.value) return
        _recordingError.value = null
        _preparing.value = true
        viewModelScope.launch {
            var stageMessage = R.string.ui_input_rejected
            try {
                val result = runCatching {
                    require(goal.isNotBlank()) { "Describe the workflow goal first" }
                    require(appQuery.isNotBlank()) { "Choose a target app first" }
                    stageMessage = R.string.skill_target_not_found
                    val apps = withContext(Dispatchers.IO) { installedAppsManager.getAllAwait() }
                    val packageName = apps.firstOrNull { it.packageName == appQuery.trim() }?.packageName
                        ?: withContext(Dispatchers.IO) {
                            installedAppsManager.findPackageAwait(appQuery.trim())
                        }
                        ?: error("Target app was not found: ${appQuery.trim()}")
                    val appLabel = installedAppsManager.getLabel(packageName).orEmpty()
                        .ifBlank { appQuery.trim() }
                    val packageInfo = withContext(Dispatchers.IO) {
                        runCatching { context.packageManager.getPackageInfo(packageName, 0) }.getOrNull()
                    }
                    val appVersion = packageInfo?.let { info ->
                        "${info.versionName.orEmpty().ifBlank { "unknown" }}(${info.longVersionCode})"
                    }.orEmpty()
                    stageMessage = R.string.skill_space_unavailable
                    val readiness = withContext(Dispatchers.IO) {
                        virtualSpaceReadiness.ensureReadyResult()
                    }
                    require(readiness.ready) { readiness.message }
                    val execution = withContext(Dispatchers.IO) {
                        UUID.randomUUID().toString().let { owner ->
                            virtualSpaceManager.beginExecution("skill-learning:$owner", "skill-learning:$owner")
                        }
                    }
                    require(execution.commandSent) { execution.detail }
                    stageMessage = R.string.skill_app_launch_failed
                    val launch = withContext(Dispatchers.IO) {
                        virtualSpaceManager.launchApp(
                            packageName = packageName,
                            launchMode = AppLaunchMode.RESUME,
                            intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK
                        )
                    }
                    val hasRenderableFrame = launch.frameReady || withContext(Dispatchers.IO) {
                        virtualSpaceManager.captureLatestPreviewJpeg() != null
                    }
                    require(launch.commandSent && hasRenderableFrame) {
                        launch.detail.ifBlank { "The target app did not render in virtual space" }
                    }
                    stageMessage = R.string.skill_recording_write_failed
                    operationRecorder.startRecording(
                        OperationRecorder.LearningSessionInfo(
                            skillName = name.trim(),
                            goal = goal.trim(),
                            packageName = packageName,
                            appLabel = appLabel,
                            captureMode = OperationRecorder.USER_DEMONSTRATION_CAPTURE_MODE,
                            appVersion = appVersion
                        )
                    )
                    lastTargetPackage = packageName
                    lastTargetVersion = appVersion
                    lastTargetLabel = appLabel
                    stageMessage = R.string.virtual_space_viewer_open_failed
                    require(virtualSpaceViewerLauncher.open()) {
                        "Could not open the virtual-space demonstration view"
                    }
                }
                if (result.isFailure) {
                    operationRecorder.stopRecording()
                    _recordingError.value = UiOperationFailure.from(requireNotNull(result.exceptionOrNull())).copy(messageRes = stageMessage)
                }
                callback(result.isSuccess)
            } finally { _preparing.value = false }
        }
    }

    fun stopRecording(onReady: () -> Unit) {
        operationRecorder.stopRecording()
        viewModelScope.launch {
            _recordingError.value = runCatching {
                operationRecorder.awaitPendingWrites()
                runCatching { recordDemonstrationPlaybook() }
                null
            }.getOrElse { UiOperationFailure.from(it).copy(messageRes = R.string.skill_recording_write_failed) }
            onReady()
        }
    }

    private suspend fun recordDemonstrationPlaybook() {
        val sessionId = operationRecorder.completedSessionId() ?: return
        val info = operationRecorder.sessionInfo.value
        val packageName = info.packageName.ifBlank { lastTargetPackage }.takeIf(String::isNotBlank) ?: return
        val operations = operationRecorder.operations.value.filter { it.success }
        if (operations.isEmpty()) return
        val goal = info.goal.trim().ifBlank { info.skillName.trim() }.ifBlank { "Recorded app workflow" }
        val steps = operations.take(30).mapIndexed { index, operation ->
            val target = operation.elementText.ifBlank { operation.elementDesc }
                .ifBlank { operation.elementId }
                .ifBlank { operation.scrollDirection }
                .ifBlank { operation.inputText }
                .replace('\n', ' ')
                .take(120)
            val action = operation.actionType.lowercase().replace('_', ' ')
            if (target.isBlank()) "${index + 1}. $action" else "${index + 1}. $action: $target"
        }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("${packageName.lowercase()}:$goal".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val now = System.currentTimeMillis()
        val appVersion = info.appVersion.ifBlank { lastTargetVersion }.takeIf(String::isNotBlank)
        knowledgeRepository.upsert(
            DeviceKnowledgeRecord(
                id = "playbook:$hash",
                kind = DeviceKnowledgeKind.WORKFLOW,
                title = (info.skillName.ifBlank { goal }).take(100),
                summary = goal.take(500),
                packageName = packageName,
                facts = buildList {
                    add("recorded_actions=${operations.size}")
                    appVersion?.let { add("recorded_app_version=$it") }
                    add("capture_mode=${info.captureMode}")
                },
                steps = steps,
                preconditions = listOf("App installation and UI may change after upgrades; verify fresh state before replay."),
                tags = listOf("playbook", "demonstration", packageName.lowercase()),
                confidence = 0.65,
                status = DeviceKnowledgeStatus.CANDIDATE,
                sourceRefs = listOf("learning:$sessionId"),
                createdAtMs = now,
                updatedAtMs = now,
                appVersion = appVersion
            )
        )
    }


    fun buildLearningPrompt(): String {
        val session = requireNotNull(operationRecorder.completedSessionId())
        val info = operationRecorder.sessionInfo.value
        val targetPackage = lastTargetPackage.ifBlank { info.packageName }
        val targetLabel = lastTargetLabel.ifBlank { info.appLabel }
        val targetVersion = lastTargetVersion.ifBlank { info.appVersion }
        val metadata = buildList {
            add("session_id=$session")
            if (targetPackage.isNotBlank()) add("target_package=$targetPackage")
            if (targetLabel.isNotBlank()) add("target_app_label=$targetLabel")
            if (targetVersion.isNotBlank()) add("target_app_version=$targetVersion")
        }.joinToString("\n")
        return skillRules.readMarkdownSection("skills.md", "demonstration_request") +
            "\n$metadata"
    }
}
