// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent

object NetworkRecoveryPolicy {
    /** Wait at most the configured network timeout, without exceeding the shared decision budget. */
    fun waitBudgetMs(configuredTimeoutMs: Long, remainingRecoveryMs: Long): Long =
        minOf(configuredTimeoutMs.coerceAtLeast(0L), remainingRecoveryMs.coerceAtLeast(0L))

    /** Task wall-clock limits, when configured, also bound a network recovery wait. */
    fun waitBudgetMs(configuredTimeoutMs: Long, remainingRecoveryMs: Long, taskWallRemainingMs: Long): Long =
        minOf(waitBudgetMs(configuredTimeoutMs, remainingRecoveryMs), taskWallRemainingMs.coerceAtLeast(0L))
}
