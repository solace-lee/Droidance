// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.evaluation

import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class EvaluationMetricsSummary(
    val resultCount: Int = 0,
    val passedCount: Int = 0,
    val passRate: Double = 0.0,
    val averageScore: Double = 0.0,
    val averageToolCalls: Double = 0.0,
    val averageDurationMillis: Long = 0L,
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val regressions: Int = 0,
    val topDiagnostics: List<Pair<String, Int>> = emptyList()
)

object EvaluationMetricsCalculator {
    fun summarize(state: EvaluationLedgerState): EvaluationMetricsSummary {
        val results = state.results
        if (results.isEmpty()) return EvaluationMetricsSummary()
        val tracesById = state.traces.associateBy(TaskEvaluationTrace::traceId)
        val traces = results.mapNotNull { tracesById[it.traceId] }
        val passed = results.count(TaskEvaluationResult::passed)
        val avgScore = results.map(TaskEvaluationResult::score).average()
        val avgTools = traces.takeIf { it.isNotEmpty() }?.map { it.tools.size.toDouble() }?.average() ?: 0.0
        val avgDuration = traces.mapNotNull(TaskEvaluationTrace::durationMillis)
            .takeIf { it.isNotEmpty() }?.average()?.roundToLong() ?: 0L
        val diagnostics = (traces.flatMap { trace ->
            trace.tools.mapNotNull(EvalToolExecution::diagnosticCode) + listOfNotNull(trace.completionDiagnosticCode)
        }).groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(4)
            .map { it.key to it.value }
        return EvaluationMetricsSummary(
            resultCount = results.size,
            passedCount = passed,
            passRate = round4(passed.toDouble() / results.size),
            averageScore = round4(avgScore),
            averageToolCalls = round4(avgTools),
            averageDurationMillis = avgDuration,
            totalInputTokens = traces.sumOf { it.inputTokens },
            totalOutputTokens = traces.sumOf { it.outputTokens },
            regressions = results.count {
                it.comparison?.kind == EvaluationRegressionKind.REGRESSED
            },
            topDiagnostics = diagnostics
        )
    }

    private fun round4(value: Double): Double = (value * 10_000.0).roundToInt() / 10_000.0
}
