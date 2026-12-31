// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

enum class FloatingAssistantMode {
    HIDDEN,
    FLOATING
}

data class FloatingAssistantSnapshot(
    val mode: FloatingAssistantMode = FloatingAssistantMode.HIDDEN,
    val revision: Long = 0L,
    val appliedRevision: Long = 0L,
    val windowVisible: Boolean = false,
    val error: String = ""
)

/**
 * Owner-process authority for the persistent floating assistant. The presentation process
 * observes snapshots and acknowledges only the exact revision it has applied.
 */
@Singleton
class FloatingAssistantCoordinator @Inject constructor() {
    private val _state = MutableStateFlow(FloatingAssistantSnapshot())
    val state: StateFlow<FloatingAssistantSnapshot> = _state.asStateFlow()

    @Synchronized
    fun request(mode: FloatingAssistantMode): FloatingAssistantSnapshot {
        val current = _state.value
        val sameRequestStillValid = current.mode == mode && current.revision > 0L && (
            current.appliedRevision < current.revision ||
                mode == FloatingAssistantMode.HIDDEN ||
                (current.windowVisible && current.error.isBlank())
            )
        if (sameRequestStillValid) return current
        return current.copy(
            mode = mode,
            revision = current.revision + 1L,
            windowVisible = if (mode == FloatingAssistantMode.HIDDEN) false else current.windowVisible,
            error = ""
        ).also { _state.value = it }
    }

    @Synchronized
    fun acknowledge(revision: Long, visible: Boolean, error: String = ""): Boolean {
        val current = _state.value
        if (revision != current.revision) return false
        _state.value = current.copy(
            appliedRevision = revision,
            windowVisible = visible,
            error = error.trim().take(240)
        )
        return true
    }

    suspend fun awaitApplied(
        requested: FloatingAssistantSnapshot,
        timeoutMs: Long
    ): FloatingAssistantSnapshot? = withTimeoutOrNull(timeoutMs) {
        state.first {
            it.revision >= requested.revision &&
                it.appliedRevision >= requested.revision
        }
    }
}
