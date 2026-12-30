// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.model.llm

/** Doubles retry headroom only when the provider explicitly reported an output-limit truncation. */
fun expandedOutputBudgetForRetry(error: Throwable, current: Int, ceiling: Int): Int = when (error) {
    is OpenAIResponsesIncompleteException -> error.expandedOutputBudget(current, ceiling)
    is ChatCompletionsStreamFormatException -> error.expandedOutputBudget(current, ceiling)
    else -> current
}
