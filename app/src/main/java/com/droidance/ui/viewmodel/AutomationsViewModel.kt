// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidance.automation.AutomationAlarmPrecision
import com.droidance.automation.AutomationCadence
import com.droidance.automation.AutomationDefinition
import com.droidance.automation.AutomationManager
import com.droidance.automation.AutomationSchedule
import com.droidance.automation.AutomationStore
import com.droidance.automation.AutomationSuggestion
import com.droidance.automation.AutomationSuggestionStatus
import com.droidance.automation.AutomationSuggestionStore
import com.droidance.automation.ProactiveRule
import com.droidance.automation.ProactiveRuleManager
import com.droidance.automation.ProactiveTriggerType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class AutomationDraftError {
    INCOMPLETE_REQUEST,
    MODEL_UNAVAILABLE,
    INVALID_RESPONSE,
    SAVE_FAILED,
    ACTION_FAILED
}

@HiltViewModel
class AutomationsViewModel @Inject constructor(
    private val store: AutomationStore,
    private val manager: AutomationManager,
    private val draftInterpreter: AutomationDraftInterpreter,
    private val proactiveManager: ProactiveRuleManager,
    private val suggestionStore: AutomationSuggestionStore
) : ViewModel() {
    val definitions: StateFlow<List<AutomationDefinition>> = store.definitions
    val occurrences = store.occurrences
    val proactiveRules: StateFlow<List<ProactiveRule>> = proactiveManager.rules
    private val _suggestions = MutableStateFlow<List<AutomationSuggestion>>(emptyList())
    val suggestions: StateFlow<List<AutomationSuggestion>> = _suggestions.asStateFlow()

    private val _draft = MutableStateFlow<AutomationDraft?>(null)
    val draft: StateFlow<AutomationDraft?> = _draft.asStateFlow()

    private val _isGeneratingDraft = MutableStateFlow(false)
    val isGeneratingDraft: StateFlow<Boolean> = _isGeneratingDraft.asStateFlow()
    private var generationJob: Job? = null
    private var generationVersion = 0L

    init {
        refreshSuggestions()
    }

    private val _draftError = MutableStateFlow<AutomationDraftError?>(null)
    val draftError: StateFlow<AutomationDraftError?> = _draftError.asStateFlow()
    private val _failure = MutableStateFlow<UiOperationFailure?>(null)
    val failure: StateFlow<UiOperationFailure?> = _failure.asStateFlow()

    fun generateDraft(instruction: String, previousDraft: AutomationDraft? = null, answer: String? = null) {
        if (instruction.isBlank() || _isGeneratingDraft.value) return
        _isGeneratingDraft.value = true
        _draftError.value = null
        _failure.value = null
        val version = ++generationVersion
        generationJob = viewModelScope.launch {
            try {
                val generated = draftInterpreter.interpret(instruction, previousDraft = previousDraft, answer = answer)
                if (version != generationVersion) return@launch
                _draft.value = generated?.copy(editingAutomationId = previousDraft?.editingAutomationId,
                    originalRequest = previousDraft?.originalRequest ?: instruction.trim())
                _draftError.value = null
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (version != generationVersion) return@launch
                _failure.value = UiOperationFailure.from(error).let {
                    if (error is InvalidAutomationDraftResponse) it.copy(messageRes = com.droidance.R.string.automation_draft_invalid_response) else it
                }
                _draftError.value = if (error is InvalidAutomationDraftResponse) AutomationDraftError.INVALID_RESPONSE else AutomationDraftError.MODEL_UNAVAILABLE
            } finally {
                if (version == generationVersion) _isGeneratingDraft.value = false
            }
        }
    }

    fun startManualDraft(instruction: String) {
        val now = ZonedDateTime.now()
        _draftError.value = null
        _failure.value = null
        _draft.value = AutomationDraft(
            title = "",
            instruction = instruction.trim(),
            schedule = AutomationSchedule(
                cadence = AutomationCadence.ONCE,
                runAtMs = now.plusMinutes(5).toInstant().toEpochMilli(),
                hour = now.hour,
                minute = now.minute,
                timeZoneId = now.zone.id
            ),
            titleWasGenerated = false,
            originalRequest = instruction.trim()
        )
    }

    fun edit(definition: AutomationDefinition) {
        _draftError.value = null
        _failure.value = null
        _draft.value = AutomationDraft(
            title = definition.title,
            instruction = definition.instruction,
            schedule = if (definition.finishedAtMs > 0L && definition.schedule.cadence in setOf(AutomationCadence.ONCE, AutomationCadence.INTERVAL)) {
                val start = System.currentTimeMillis() +
                    if (definition.schedule.cadence == AutomationCadence.INTERVAL) definition.schedule.intervalMinutes * 60_000L else 300_000L
                definition.schedule.copy(runAtMs = start, endAtMs = if (definition.schedule.endAtMs > 0L)
                    start + (definition.schedule.endAtMs - definition.schedule.runAtMs) else 0L)
            } else definition.schedule,
            titleWasGenerated = definition.titleWasGenerated,
            editingAutomationId = definition.id,
            originalRequest = definition.originalRequest
        )
    }

    fun dismissDraft() {
        generationVersion++
        generationJob?.cancel()
        _isGeneratingDraft.value = false
        _draft.value = null
        _draftError.value = null
        _failure.value = null
    }

    fun clearDraftError() {
        _draftError.value = null
        _failure.value = null
    }

    fun saveDraft(
        title: String,
        instruction: String,
        schedule: AutomationSchedule
    ) {
        val currentDraft = _draft.value ?: return
        try {
            if (currentDraft.editingAutomationId == null) {
                manager.create(title, instruction, currentDraft.titleWasGenerated && title == currentDraft.title,
                    schedule, originalRequest = currentDraft.originalRequest)
            } else {
                checkNotNull(manager.update(currentDraft.editingAutomationId, title, instruction,
                    schedule, originalRequest = currentDraft.originalRequest))
            }
            currentDraft.suggestionId?.let { id ->
                runCatching { suggestionStore.markAccepted(id) }
                refreshSuggestions()
            }
            _draft.value = null
            _draftError.value = null
            _failure.value = null
        } catch (error: Exception) {
            _failure.value = UiOperationFailure.from(error)
            _draftError.value = AutomationDraftError.SAVE_FAILED
        }
    }

    private fun changePlan(action: () -> Unit) {
        runCatching(action).onSuccess { _draftError.value = null; _failure.value = null }
            .onFailure { _failure.value = UiOperationFailure.from(it); _draftError.value = AutomationDraftError.ACTION_FAILED }
    }

    fun setEnabled(id: String, enabled: Boolean) = changePlan { manager.setEnabled(id, enabled) }
    fun runNow(id: String) = changePlan { checkNotNull(manager.runNow(id)) }
    fun delete(id: String) = changePlan { manager.delete(id) }
    fun retryDelivery(occurrenceId: String) = changePlan { manager.retryDelivery(occurrenceId) }

    fun createProactiveRule(
        title: String,
        instruction: String,
        triggerType: ProactiveTriggerType,
        packageFilter: String,
        keyword: String,
        excludeKeyword: String,
        autoRun: Boolean,
        networkNameFilter: String = "",
        deviceNameFilter: String = "",
        timeOfDay: String = "",
        batteryThreshold: Int = 20
    ) = proactiveChange {
        val now = System.currentTimeMillis()
        proactiveManager.upsert(
            ProactiveRule(
                title = title.trim(),
                instruction = instruction.trim(),
                triggerType = triggerType,
                packageFilter = packageFilter.trim(),
                keyword = keyword.trim(),
                excludeKeyword = excludeKeyword.trim(),
                networkNameFilter = networkNameFilter.trim(),
                deviceNameFilter = deviceNameFilter.trim(),
                timeOfDay = timeOfDay.trim(),
                batteryThreshold = batteryThreshold.coerceIn(1, 100),
                autoRun = autoRun,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
    }

    fun setProactiveEnabled(id: String, enabled: Boolean) =
        proactiveChange { proactiveManager.setEnabled(id, enabled) }

    fun deleteProactive(id: String) = proactiveChange { proactiveManager.delete(id) }

    fun runProactiveNow(id: String) = proactiveChange {
        check(proactiveManager.runNow(id)) { "PROACTIVE_RUN_FAILED" }
    }

    fun useSuggestion(suggestion: AutomationSuggestion) {
        val now = ZonedDateTime.now()
        _draft.value = AutomationDraft(
            title = suggestion.title,
            instruction = suggestion.instruction,
            schedule = AutomationSchedule(
                cadence = AutomationCadence.DAILY,
                runAtMs = now.toInstant().toEpochMilli(),
                hour = now.hour,
                minute = now.minute,
                timeZoneId = now.zone.id
            ),
            originalRequest = suggestion.instruction,
            titleWasGenerated = false,
            suggestionId = suggestion.id
        )
        _draftError.value = null
        _failure.value = null
    }

    fun dismissSuggestion(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { suggestionStore.dismiss(id) }
            }
            refreshSuggestions()
        }
    }

    private fun refreshSuggestions() {
        viewModelScope.launch {
            _suggestions.value = withContext(Dispatchers.IO) {
                runCatching {
                    suggestionStore.snapshot().suggestions.filter {
                        it.status == AutomationSuggestionStatus.PENDING
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    private fun proactiveChange(action: () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                _draftError.value = null
                _failure.value = null
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _failure.value = UiOperationFailure.from(error)
                _draftError.value = AutomationDraftError.ACTION_FAILED
            }
        }
    }

    fun alarmPrecision(): AutomationAlarmPrecision = manager.alarmPrecision()
}
