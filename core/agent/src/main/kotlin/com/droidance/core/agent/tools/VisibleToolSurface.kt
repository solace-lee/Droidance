// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.tools

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Exact model-facing tool names for the current round; read-only for self introspection. */
class VisibleToolSurface(names: Set<String>) : AbstractCoroutineContextElement(Key) {
    val names: Set<String> = names.toSet()

    companion object Key : CoroutineContext.Key<VisibleToolSurface>
}
