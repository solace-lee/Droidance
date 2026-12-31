// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.ports

/**
 * Connectivity boundary for recovering a model request interrupted by a network outage.
 * Implementations must return promptly from [isAvailable] and stay cancellable in [awaitAvailable].
 */
interface NetworkRecoveryPort {
    /**
     * @param requireValidatedInternet true for public API endpoints; false for loopback or LAN endpoints
     * that can remain reachable without an OS-validated internet connection.
     */
    fun isAvailable(requireValidatedInternet: Boolean): Boolean

    /** Suspends until a matching network is available or [timeoutMs] elapses. */
    suspend fun awaitAvailable(timeoutMs: Long, requireValidatedInternet: Boolean): Boolean
}
