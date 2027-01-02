// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class ProactiveEventBus @Inject constructor() {
    private val mutable = MutableSharedFlow<ProactiveEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ProactiveEvent> = mutable.asSharedFlow()

    fun publish(event: ProactiveEvent) {
        mutable.tryEmit(event)
    }

    suspend fun await(
        timeoutMs: Long,
        predicate: (ProactiveEvent) -> Boolean = { true }
    ): ProactiveEvent? = withTimeoutOrNull(timeoutMs.coerceIn(100L, 30_000L)) {
        events.first(predicate)
    }
}
