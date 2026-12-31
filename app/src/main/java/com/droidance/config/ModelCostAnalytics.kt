// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.config

import com.droidance.config.TokenUsageRepository.DailyUsage

data class ModelTurnObservation(
    val providerId: String,
    val modelId: String,
    val terminalStatus: String?,
    val durationMs: Long?,
    val diagnosticCode: String?
)

data class ModelFailureStat(
    val code: String,
    val count: Int
)

data class ModelFallbackChain(
    val providerId: String,
    val providerName: String,
    val defaultModel: String,
    val models: List<String>,
    val currentModel: String,
    val downgraded: Boolean
)

data class ModelPerformanceRow(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val calls: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val totalTokens: Long,
    val cachedInputTokens: Long,
    val cacheReportedInputTokens: Long,
    val cacheReportedCalls: Long,
    val cacheHitRate: Double?,
    val turns: Int,
    val successes: Int,
    val failures: Int,
    val interrupted: Int,
    val successRate: Double?,
    val averageLatencyMs: Long?,
    val avgTokensPerCall: Long?,
    val failuresByReason: List<ModelFailureStat>
)

data class ModelCostSummary(
    val totalCalls: Long = 0L,
    val totalTokens: Long = 0L,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedInputTokens: Long = 0L,
    val cacheReportedInputTokens: Long = 0L,
    val cacheReportedCalls: Long = 0L,
    val cacheHitRate: Double? = null,
    val totalTurns: Int = 0,
    val successfulTurns: Int = 0,
    val failedTurns: Int = 0,
    val interruptedTurns: Int = 0,
    val successRate: Double? = null,
    val averageLatencyMs: Long? = null,
    val models: List<ModelPerformanceRow> = emptyList(),
    val fallbackChains: List<ModelFallbackChain> = emptyList()
) {
    val hasData: Boolean get() = totalCalls > 0L || totalTurns > 0 || fallbackChains.isNotEmpty()
}

/**
 * Pure aggregation over provider-reported token usage and durable turn outcomes.
 * Missing provider counts stay missing; no cost is invented when a provider does not report it.
 */
object ModelCostAnalytics {
    private data class RowKey(val providerName: String, val modelId: String)

    private class RowAccumulator(var providerId: String = "") {
        var calls: Long = 0L
        var promptTokens: Long = 0L
        var completionTokens: Long = 0L
        var cachedInputTokens: Long = 0L
        var cacheReportedInputTokens: Long = 0L
        var cacheReportedCalls: Long = 0L
        var turns: Int = 0
        var successes: Int = 0
        var failures: Int = 0
        var interrupted: Int = 0
        var latencyTotalMs: Long = 0L
        var latencySamples: Int = 0
        val failureCodes: MutableMap<String, Int> = mutableMapOf()
    }

    fun build(
        dailyUsage: List<DailyUsage>,
        turns: List<ModelTurnObservation>,
        providerNames: Map<String, String> = emptyMap(),
        fallbackChains: List<ModelFallbackChain> = emptyList()
    ): ModelCostSummary {
        val rows = linkedMapOf<RowKey, RowAccumulator>()

        fun accumulator(providerName: String, modelId: String): RowAccumulator {
            val key = RowKey(providerName.ifBlank { "unknown" }, modelId.ifBlank { "unknown" })
            return rows.getOrPut(key) { RowAccumulator() }
        }

        dailyUsage.forEach { usage ->
            val acc = accumulator(usage.provider, usage.model)
            acc.calls += usage.calls
            acc.promptTokens += usage.promptTokens
            acc.completionTokens += usage.completionTokens
            acc.cachedInputTokens += usage.cachedInputTokens
            acc.cacheReportedInputTokens += usage.cacheReportedInputTokens
            acc.cacheReportedCalls += usage.cacheReportedCalls
        }

        var latencyTotal = 0L
        var latencySamples = 0
        var totalSuccesses = 0
        var totalFailures = 0
        var totalInterrupted = 0

        turns.forEach { turn ->
            val providerName = providerNames[turn.providerId]?.takeIf(String::isNotBlank)
                ?: turn.providerId.ifBlank { "unknown" }
            val acc = accumulator(providerName, turn.modelId)
            if (turn.providerId.isNotBlank()) acc.providerId = turn.providerId
            acc.turns += 1
            val status = turn.terminalStatus?.trim()?.lowercase().orEmpty()
            when (status) {
                "done", "direct_reply", "completed", "success", "succeeded" -> {
                    acc.successes += 1
                    totalSuccesses += 1
                }
                "failed", "error", "system_error" -> {
                    acc.failures += 1
                    totalFailures += 1
                    val code = turn.diagnosticCode?.trim()?.uppercase()?.takeIf(String::isNotBlank)
                        ?: "UNKNOWN_FAILURE"
                    acc.failureCodes[code] = (acc.failureCodes[code] ?: 0) + 1
                }
                "cancelled", "canceled", "interrupted", "aborted" -> {
                    acc.interrupted += 1
                    totalInterrupted += 1
                }
            }
            val duration = turn.durationMs?.takeIf { it >= 0L }
            if (duration != null) {
                acc.latencyTotalMs += duration
                acc.latencySamples += 1
                latencyTotal += duration
                latencySamples += 1
            }
        }

        val models = rows.map { (key, acc) ->
            val totalTokens = acc.promptTokens + acc.completionTokens
            val denied = acc.successes + acc.failures
            ModelPerformanceRow(
                providerId = acc.providerId.ifBlank { key.providerName },
                providerName = key.providerName,
                modelId = key.modelId,
                calls = acc.calls,
                promptTokens = acc.promptTokens,
                completionTokens = acc.completionTokens,
                totalTokens = totalTokens,
                cachedInputTokens = acc.cachedInputTokens,
                cacheReportedInputTokens = acc.cacheReportedInputTokens,
                cacheReportedCalls = acc.cacheReportedCalls,
                cacheHitRate = if (acc.cacheReportedInputTokens > 0L) {
                    acc.cachedInputTokens.toDouble() / acc.cacheReportedInputTokens.toDouble()
                } else null,
                turns = acc.turns,
                successes = acc.successes,
                failures = acc.failures,
                interrupted = acc.interrupted,
                successRate = if (denied > 0) acc.successes.toDouble() / denied.toDouble() else null,
                averageLatencyMs = if (acc.latencySamples > 0) acc.latencyTotalMs / acc.latencySamples else null,
                avgTokensPerCall = if (acc.calls > 0) totalTokens / acc.calls else null,
                failuresByReason = acc.failureCodes.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .map { ModelFailureStat(it.key, it.value) }
            )
        }.sortedWith(
            compareByDescending<ModelPerformanceRow> { it.totalTokens }
                .thenByDescending { it.calls }
                .thenBy { it.providerName }
                .thenBy { it.modelId }
        )

        val prompt = models.sumOf(ModelPerformanceRow::promptTokens)
        val completion = models.sumOf(ModelPerformanceRow::completionTokens)
        val cached = models.sumOf(ModelPerformanceRow::cachedInputTokens)
        val cacheReported = models.sumOf(ModelPerformanceRow::cacheReportedInputTokens)
        val decided = totalSuccesses + totalFailures
        return ModelCostSummary(
            totalCalls = models.sumOf(ModelPerformanceRow::calls),
            totalTokens = prompt + completion,
            promptTokens = prompt,
            completionTokens = completion,
            cachedInputTokens = cached,
            cacheReportedInputTokens = cacheReported,
            cacheReportedCalls = models.sumOf(ModelPerformanceRow::cacheReportedCalls),
            cacheHitRate = if (cacheReported > 0L) cached.toDouble() / cacheReported.toDouble() else null,
            totalTurns = models.sumOf(ModelPerformanceRow::turns),
            successfulTurns = totalSuccesses,
            failedTurns = totalFailures,
            interruptedTurns = totalInterrupted,
            successRate = if (decided > 0) totalSuccesses.toDouble() / decided.toDouble() else null,
            averageLatencyMs = if (latencySamples > 0) latencyTotal / latencySamples else null,
            models = models,
            fallbackChains = fallbackChains
        )
    }
}
