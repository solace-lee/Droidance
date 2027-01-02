// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidance.core.knowledge.memory.DurableMemoryDocument
import com.droidance.core.knowledge.memory.LongTermMemoryStore
import com.droidance.core.knowledge.memory.MemoryDisplaySaveResult
import com.droidance.core.knowledge.memory.PersonalMemoryItem
import com.droidance.core.knowledge.memory.PersonalMemoryRejectedException
import com.droidance.core.knowledge.memory.PersonalMemoryScope
import com.droidance.core.knowledge.memory.ProfileStore
import com.droidance.memory.PersonalMemoryStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PersonalMemoryEditError {
    SENSITIVE_REJECTED,
    CONTENT_TOO_SHORT,
    TARGET_REQUIRED,
    SAVE_FAILED
}

@HiltViewModel
class MemoryViewModel @Inject constructor(
    private val profileStore: ProfileStore,
    private val longTermMemoryStore: LongTermMemoryStore,
    private val personalMemoryStore: PersonalMemoryStore
) : ViewModel() {
    private val _userProfile = MutableStateFlow("")
    val userProfile: StateFlow<String> = _userProfile
    private val _longTermMemory = MutableStateFlow("")
    val longTermMemory: StateFlow<String> = _longTermMemory

    private val _isEditingUserProfile = MutableStateFlow(false)
    val isEditingUserProfile: StateFlow<Boolean> = _isEditingUserProfile
    private val _editingUserProfileText = MutableStateFlow("")
    val editingUserProfileText: StateFlow<String> = _editingUserProfileText
    private var editingUserProfileSource = ""

    private val _isEditingMemory = MutableStateFlow(false)
    val isEditingMemory: StateFlow<Boolean> = _isEditingMemory
    private val _editingMemoryText = MutableStateFlow("")
    val editingMemoryText: StateFlow<String> = _editingMemoryText
    private var editingLongTermMemorySource = ""

    private val _memoryDisplaySaveResult = MutableStateFlow<MemoryDisplaySaveResult?>(null)
    val memoryDisplaySaveResult: StateFlow<MemoryDisplaySaveResult?> = _memoryDisplaySaveResult

    private val _personalMemories = MutableStateFlow<List<PersonalMemoryItem>>(emptyList())
    val personalMemories: StateFlow<List<PersonalMemoryItem>> = _personalMemories
    private val _personalMemoryError = MutableStateFlow<PersonalMemoryEditError?>(null)
    val personalMemoryError: StateFlow<PersonalMemoryEditError?> = _personalMemoryError

    init {
        load()
        refreshPersonalMemories()
        viewModelScope.launch {
            profileStore.updates.collect { content ->
                _userProfile.value = DurableMemoryDocument.displayProjection(content)
            }
        }
    }

    fun load() {
        _userProfile.value = profileStore.readForDisplay()
        _longTermMemory.value = longTermMemoryStore.readForDisplay()
    }

    fun refreshPersonalMemories() {
        viewModelScope.launch {
            _personalMemories.value = withContext(Dispatchers.IO) {
                runCatching { personalMemoryStore.items() }.getOrDefault(emptyList())
            }
        }
    }

    fun clearPersonalMemoryError() {
        _personalMemoryError.value = null
    }

    fun savePersonalMemory(
        id: String?,
        content: String,
        scope: PersonalMemoryScope,
        target: String,
        expiresInDays: Int,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val expiresAt = expiresInDays.takeIf { it > 0 }?.let { now + it * 86_400_000L }
                    if (id == null) {
                        personalMemoryStore.upsert(
                            content = content,
                            scope = scope,
                            target = target,
                            source = "manual",
                            expiresAtMs = expiresAt,
                            nowMs = now
                        )
                    } else {
                        personalMemoryStore.update(
                            id = id,
                            content = content,
                            scope = scope,
                            target = target,
                            source = "manual",
                            expiresAtMs = expiresAt,
                            nowMs = now
                        ) ?: error("PERSONAL_MEMORY_NOT_FOUND")
                    }
                    _personalMemories.value = personalMemoryStore.items(now)
                }
                _personalMemoryError.value = null
                onSaved()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: PersonalMemoryRejectedException) {
                _personalMemoryError.value = when (error.reason) {
                    "MEMORY_SENSITIVE_REJECTED" -> PersonalMemoryEditError.SENSITIVE_REJECTED
                    "MEMORY_TARGET_REQUIRED" -> PersonalMemoryEditError.TARGET_REQUIRED
                    "MEMORY_TOO_SHORT" -> PersonalMemoryEditError.CONTENT_TOO_SHORT
                    else -> PersonalMemoryEditError.SAVE_FAILED
                }
            } catch (_: Exception) {
                _personalMemoryError.value = PersonalMemoryEditError.SAVE_FAILED
            }
        }
    }

    fun deletePersonalMemory(id: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching { personalMemoryStore.delete(id) }.getOrDefault(false)
            }
            if (deleted) {
                _personalMemories.value = withContext(Dispatchers.IO) {
                    runCatching { personalMemoryStore.items() }.getOrDefault(emptyList())
                }
            }
        }
    }

    fun startEditUserProfile() {
        val snapshot = profileStore.editSnapshot()
        editingUserProfileSource = snapshot.sourceDocument
        _editingUserProfileText.value = snapshot.displayText
        _memoryDisplaySaveResult.value = null
        _isEditingUserProfile.value = true
    }

    fun onUserProfileTextChanged(text: String) {
        _editingUserProfileText.value = text
        _memoryDisplaySaveResult.value = null
    }

    fun saveUserProfile() {
        val result = profileStore.saveDisplayEdit(
            sourceDocument = editingUserProfileSource,
            editedDisplay = _editingUserProfileText.value
        )
        _memoryDisplaySaveResult.value = result.takeUnless { it == MemoryDisplaySaveResult.SAVED }
        if (result != MemoryDisplaySaveResult.SAVED) return
        _userProfile.value = profileStore.readForDisplay()
        _isEditingUserProfile.value = false
    }

    fun cancelEditUserProfile() {
        _memoryDisplaySaveResult.value = null
        _isEditingUserProfile.value = false
    }

    fun startEditMemory() {
        val snapshot = longTermMemoryStore.editSnapshot()
        editingLongTermMemorySource = snapshot.sourceDocument
        _editingMemoryText.value = snapshot.displayText
        _memoryDisplaySaveResult.value = null
        _isEditingMemory.value = true
    }

    fun onMemoryTextChanged(text: String) {
        _editingMemoryText.value = text
        _memoryDisplaySaveResult.value = null
    }

    fun saveMemory() {
        val result = longTermMemoryStore.saveDisplayEdit(
            sourceDocument = editingLongTermMemorySource,
            editedDisplay = _editingMemoryText.value
        )
        _memoryDisplaySaveResult.value = result.takeUnless { it == MemoryDisplaySaveResult.SAVED }
        if (result != MemoryDisplaySaveResult.SAVED) return
        _longTermMemory.value = longTermMemoryStore.readForDisplay()
        _isEditingMemory.value = false
    }

    fun cancelEditMemory() {
        _memoryDisplaySaveResult.value = null
        _isEditingMemory.value = false
    }
}
