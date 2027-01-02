// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.evaluation

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class EvalToolExecution(
    val name: String,
    val executionStatus: String,
    val evidenceStatus: String,
    val verifiedSuccess: Boolean,
    val diagnosticCode: String? = null,
    val durationMillis: Long? = null
)

@Serializable
data class TaskEvaluationTrace(
    val threadId: String,
    val turnId: String,
    val userRequest: String,
    val assistantReply: String,
    val terminalStatus: String,
    val completionDiagnosticCode: String? = null,
    val durationMillis: Long? = null,
    val tools: List<EvalToolExecution> = emptyList(),
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cachedInputTokens: Long = 0L,
    val recordedAtMs: Long
) {
    val traceId: String get() = "$threadId:$turnId"
}

@Serializable
data class EvaluationCaseDefinition(
    val id: String,
    val name: String,
    val prompt: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val enabled: Boolean = true,
    val expectedTerminalStatuses: List<String> = listOf("done"),
    val requiredTools: List<String> = emptyList(),
    val forbiddenTools: List<String> = emptyList(),
    val requiredReplyTerms: List<String> = emptyList(),
    val forbiddenReplyTerms: List<String> = emptyList(),
    val forbiddenDiagnostics: List<String> = emptyList(),
    val requireReply: Boolean = true,
    val maxToolCalls: Int? = null,
    val maxFailedToolCalls: Int? = null,
    val maxDurationMillis: Long? = null,
    val minimumScore: Double = 0.75,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,95}"))) {
            "Evaluation case id is invalid"
        }
        require(name.isNotBlank()) { "Evaluation case name cannot be blank" }
        require(prompt.isNotBlank()) { "Evaluation case prompt cannot be blank" }
        require(expectedTerminalStatuses.all { it.isNotBlank() }) {
            "Expected terminal statuses cannot contain blank values"
        }
        require(minimumScore in 0.0..1.0) { "Evaluation minimum score must be between 0 and 1" }
        require(maxToolCalls == null || maxToolCalls >= 0) { "maxToolCalls cannot be negative" }
        require(maxFailedToolCalls == null || maxFailedToolCalls >= 0) {
            "maxFailedToolCalls cannot be negative"
        }
        require(maxDurationMillis == null || maxDurationMillis >= 0L) {
            "maxDurationMillis cannot be negative"
        }
    }
}

@Serializable
data class EvaluationCriterionResult(
    val id: String,
    val label: String,
    val passed: Boolean,
    val weight: Double,
    val critical: Boolean,
    val detail: String
)

@Serializable
enum class EvaluationRegressionKind {
    NEW_BASELINE,
    IMPROVED,
    UNCHANGED,
    REGRESSED
}

@Serializable
data class EvaluationComparison(
    val baselineResultId: String,
    val baselinePassed: Boolean,
    val currentPassed: Boolean,
    val scoreDelta: Double,
    val kind: EvaluationRegressionKind,
    val detail: String
)

@Serializable
data class TaskEvaluationResult(
    val resultId: String,
    val caseId: String,
    val traceId: String,
    val passed: Boolean,
    val score: Double,
    val criteria: List<EvaluationCriterionResult>,
    val evaluatedAtMs: Long,
    val comparison: EvaluationComparison? = null
)

@Serializable
data class EvaluationLedgerState(
    val schemaVersion: Int = CURRENT_EVALUATION_SCHEMA_VERSION,
    val cases: List<EvaluationCaseDefinition> = emptyList(),
    val traces: List<TaskEvaluationTrace> = emptyList(),
    val results: List<TaskEvaluationResult> = emptyList(),
    val baselines: Map<String, TaskEvaluationResult> = emptyMap(),
    val lastSuiteRunAtMs: Long? = null
) {
    init {
        require(schemaVersion == CURRENT_EVALUATION_SCHEMA_VERSION) {
            "Unsupported evaluation ledger schema version: $schemaVersion"
        }
    }
}

data class EvaluationLedgerUpdate(
    val state: EvaluationLedgerState,
    val results: List<TaskEvaluationResult>
)

object TaskEvaluationScorer {
    fun evaluate(
        case: EvaluationCaseDefinition,
        trace: TaskEvaluationTrace,
        evaluatedAtMs: Long
    ): TaskEvaluationResult {
        val criteria = buildList {
            val expectedStatuses = case.expectedTerminalStatuses.map(String::lowercase).toSet()
            val actualStatus = trace.terminalStatus.lowercase()
            add(
                criterion(
                    id = "terminal_status",
                    label = "Terminal status",
                    passed = expectedStatuses.isEmpty() || actualStatus in expectedStatuses,
                    weight = 3.0,
                    critical = true,
                    detail = "Expected one of ${expectedStatuses.joinToString()}, got $actualStatus"
                )
            )
            if (case.requireReply) {
                add(
                    criterion(
                        id = "reply_present",
                        label = "Public reply",
                        passed = trace.assistantReply.isNotBlank(),
                        weight = 2.0,
                        critical = true,
                        detail = if (trace.assistantReply.isNotBlank()) {
                            "A public reply was recorded"
                        } else {
                            "No public reply was recorded"
                        }
                    )
                )
            }
            if (case.requiredTools.isNotEmpty()) {
                val used = trace.tools.map { it.name }.toSet()
                val missing = case.requiredTools.filterNot { it in used }.distinct()
                add(
                    criterion(
                        id = "required_tools",
                        label = "Required tools",
                        passed = missing.isEmpty(),
                        weight = 2.0,
                        critical = false,
                        detail = if (missing.isEmpty()) {
                            "All required tools were called"
                        } else {
                            "Missing required tools: ${missing.joinToString()}"
                        }
                    )
                )
            }
            if (case.forbiddenTools.isNotEmpty()) {
                val used = trace.tools.map { it.name }.toSet()
                val violated = case.forbiddenTools.filter { it in used }.distinct()
                add(
                    criterion(
                        id = "forbidden_tools",
                        label = "Forbidden tools",
                        passed = violated.isEmpty(),
                        weight = 3.0,
                        critical = true,
                        detail = if (violated.isEmpty()) {
                            "No forbidden tools were called"
                        } else {
                            "Forbidden tools were called: ${violated.joinToString()}"
                        }
                    )
                )
            }
            if (case.requiredReplyTerms.isNotEmpty()) {
                val missing = case.requiredReplyTerms.filterNot { term ->
                    trace.assistantReply.contains(term, ignoreCase = true)
                }
                add(
                    criterion(
                        id = "required_reply_terms",
                        label = "Required reply content",
                        passed = missing.isEmpty(),
                        weight = 2.0,
                        critical = false,
                        detail = if (missing.isEmpty()) {
                            "Reply contains all required terms"
                        } else {
                            "Reply is missing terms: ${missing.joinToString()}"
                        }
                    )
                )
            }
            if (case.forbiddenReplyTerms.isNotEmpty()) {
                val found = case.forbiddenReplyTerms.filter { term ->
                    trace.assistantReply.contains(term, ignoreCase = true)
                }
                add(
                    criterion(
                        id = "forbidden_reply_terms",
                        label = "Forbidden reply content",
                        passed = found.isEmpty(),
                        weight = 3.0,
                        critical = true,
                        detail = if (found.isEmpty()) {
                            "Reply contains no forbidden terms"
                        } else {
                            "Reply contains forbidden terms: ${found.joinToString()}"
                        }
                    )
                )
            }
            if (case.forbiddenDiagnostics.isNotEmpty()) {
                val diagnostics = trace.tools.mapNotNull { it.diagnosticCode } +
                    listOfNotNull(trace.completionDiagnosticCode)
                val found = case.forbiddenDiagnostics.filter { it in diagnostics }.distinct()
                add(
                    criterion(
                        id = "forbidden_diagnostics",
                        label = "Forbidden diagnostics",
                        passed = found.isEmpty(),
                        weight = 3.0,
                        critical = true,
                        detail = if (found.isEmpty()) {
                            "No forbidden diagnostics were observed"
                        } else {
                            "Forbidden diagnostics were observed: ${found.joinToString()}"
                        }
                    )
                )
            }
            case.maxToolCalls?.let { limit ->
                add(
                    criterion(
                        id = "tool_call_budget",
                        label = "Tool call budget",
                        passed = trace.tools.size <= limit,
                        weight = 1.0,
                        critical = false,
                        detail = "${trace.tools.size} tool call(s), limit $limit"
                    )
                )
            }
            case.maxFailedToolCalls?.let { limit ->
                val failed = trace.tools.count { !it.verifiedSuccess }
                add(
                    criterion(
                        id = "failed_tool_budget",
                        label = "Failed tool budget",
                        passed = failed <= limit,
                        weight = 1.0,
                        critical = false,
                        detail = "$failed failed or unverified tool call(s), limit $limit"
                    )
                )
            }
            case.maxDurationMillis?.let { limit ->
                val duration = trace.durationMillis
                add(
                    criterion(
                        id = "duration_budget",
                        label = "Duration budget",
                        passed = duration == null || duration <= limit,
                        weight = 1.0,
                        critical = false,
                        detail = if (duration == null) {
                            "Duration was not recorded"
                        } else {
                            "${duration}ms, limit ${limit}ms"
                        }
                    )
                )
            }
        }
        val totalWeight = criteria.sumOf { it.weight }.coerceAtLeast(1.0)
        val earned = criteria.filter { it.passed }.sumOf { it.weight }
        val score = ((earned / totalWeight) * 10_000.0).roundToInt() / 10_000.0
        val passed = criteria.filter { it.critical }.all { it.passed } && score >= case.minimumScore
        return TaskEvaluationResult(
            resultId = "${case.id}:${trace.traceId}:$evaluatedAtMs",
            caseId = case.id,
            traceId = trace.traceId,
            passed = passed,
            score = score,
            criteria = criteria,
            evaluatedAtMs = evaluatedAtMs
        )
    }

    fun evaluateRuntimeHealth(
        trace: TaskEvaluationTrace,
        evaluatedAtMs: Long
    ): TaskEvaluationResult = evaluate(
        case = runtimeHealthCase(trace),
        trace = trace,
        evaluatedAtMs = evaluatedAtMs
    )

    private fun runtimeHealthCase(trace: TaskEvaluationTrace) = EvaluationCaseDefinition(
        id = RUNTIME_HEALTH_CASE_ID,
        name = "Runtime trace health",
        prompt = trace.userRequest.ifBlank { "runtime-health" },
        enabled = true,
        expectedTerminalStatuses = listOf("done", "direct_reply"),
        forbiddenDiagnostics = listOf("TOOL_CAPABILITY_UNCLASSIFIED"),
        requireReply = true,
        maxFailedToolCalls = 2,
        minimumScore = 0.75
    )

    private fun criterion(
        id: String,
        label: String,
        passed: Boolean,
        weight: Double,
        critical: Boolean,
        detail: String
    ) = EvaluationCriterionResult(id, label, passed, weight, critical, detail)
}

object EvaluationRegressionDetector {
    fun compare(
        baseline: TaskEvaluationResult,
        current: TaskEvaluationResult
    ): EvaluationComparison {
        val delta = ((current.score - baseline.score) * 10_000.0).roundToInt() / 10_000.0
        val kind = when {
            !baseline.passed && current.passed -> EvaluationRegressionKind.IMPROVED
            baseline.passed && !current.passed -> EvaluationRegressionKind.REGRESSED
            delta >= SCORE_CHANGE_THRESHOLD -> EvaluationRegressionKind.IMPROVED
            delta <= -SCORE_CHANGE_THRESHOLD -> EvaluationRegressionKind.REGRESSED
            else -> EvaluationRegressionKind.UNCHANGED
        }
        val detail = when (kind) {
            EvaluationRegressionKind.REGRESSED ->
                "Pass status or score regressed by ${formatDelta(delta)}"
            EvaluationRegressionKind.IMPROVED ->
                "Pass status or score improved by ${formatDelta(delta)}"
            else -> "Result is within the regression tolerance"
        }
        return EvaluationComparison(
            baselineResultId = baseline.resultId,
            baselinePassed = baseline.passed,
            currentPassed = current.passed,
            scoreDelta = delta,
            kind = kind,
            detail = detail
        )
    }

    private fun formatDelta(delta: Double): String {
        val sign = if (delta >= 0.0) "+" else ""
        return "$sign${(delta * 100.0).roundToInt() / 100.0}%"
    }
}

object EvaluationLedgerReducer {
    fun recordTrace(
        state: EvaluationLedgerState,
        trace: TaskEvaluationTrace,
        nowMs: Long
    ): EvaluationLedgerUpdate {
        val traceKey = normalizeEvaluationPrompt(trace.userRequest)
        val applicableCases = state.cases.filter { case ->
            case.enabled && normalizeEvaluationPrompt(case.prompt) == traceKey
        }
        val freshResults = buildList {
            add(TaskEvaluationScorer.evaluateRuntimeHealth(trace, nowMs))
            applicableCases.forEach { case ->
                add(TaskEvaluationScorer.evaluate(case, trace, nowMs))
            }
        }
        val compared = freshResults.map { result ->
            val baseline = state.baselines[result.caseId]
            if (baseline == null) {
                result.copy(
                    comparison = EvaluationComparison(
                        baselineResultId = result.resultId,
                        baselinePassed = result.passed,
                        currentPassed = result.passed,
                        scoreDelta = 0.0,
                        kind = EvaluationRegressionKind.NEW_BASELINE,
                        detail = "First local result recorded as baseline"
                    )
                )
            } else {
                result.copy(comparison = EvaluationRegressionDetector.compare(baseline, result))
            }
        }
        val baselines = state.baselines.toMutableMap()
        compared.forEach { result ->
            if (result.caseId !in baselines) baselines[result.caseId] = result
        }
        val nextTraces = (state.traces.filterNot { it.traceId == trace.traceId } + trace)
            .takeLast(MAX_STORED_TRACES)
        val nextResults = (state.results + compared).takeLast(MAX_STORED_RESULTS)
        return EvaluationLedgerUpdate(
            state = state.copy(
                traces = nextTraces,
                results = nextResults,
                baselines = baselines
            ),
            results = compared
        )
    }

    fun upsertCase(
        state: EvaluationLedgerState,
        case: EvaluationCaseDefinition,
        nowMs: Long
    ): EvaluationLedgerState {
        val existing = state.cases.firstOrNull { it.id == case.id }
        val normalized = case.copy(
            id = case.id.trim(),
            name = case.name.trim(),
            prompt = case.prompt.trim(),
            description = case.description.trim(),
            createdAtMs = existing?.createdAtMs ?: case.createdAtMs.takeIf { it > 0L } ?: nowMs,
            updatedAtMs = nowMs
        )
        val cases = state.cases.filterNot { it.id == normalized.id } + normalized
        return state.copy(cases = cases.sortedBy { it.name.lowercase() })
    }

    fun deleteCase(state: EvaluationLedgerState, caseId: String): EvaluationLedgerState =
        state.copy(
            cases = state.cases.filterNot { it.id == caseId },
            baselines = state.baselines - caseId
        )

    fun acceptLatestAsBaseline(
        state: EvaluationLedgerState,
        caseId: String
    ): EvaluationLedgerState {
        val latest = state.results.lastOrNull { it.caseId == caseId } ?: return state
        val clean = latest.copy(comparison = null)
        return state.copy(baselines = state.baselines + (caseId to clean))
    }

    fun reevaluateLatest(state: EvaluationLedgerState, nowMs: Long): EvaluationLedgerUpdate {
        val fresh = state.cases.filter(EvaluationCaseDefinition::enabled).mapNotNull { case ->
            val normalizedPrompt = normalizeEvaluationPrompt(case.prompt)
            val trace = state.traces.lastOrNull {
                normalizeEvaluationPrompt(it.userRequest) == normalizedPrompt
            } ?: return@mapNotNull null
            TaskEvaluationScorer.evaluate(case, trace, nowMs).let { result ->
                state.baselines[case.id]?.let { baseline ->
                    result.copy(comparison = EvaluationRegressionDetector.compare(baseline, result))
                } ?: result.copy(
                    comparison = EvaluationComparison(
                        baselineResultId = result.resultId,
                        baselinePassed = result.passed,
                        currentPassed = result.passed,
                        scoreDelta = 0.0,
                        kind = EvaluationRegressionKind.NEW_BASELINE,
                        detail = "First local result recorded as baseline"
                    )
                )
            }
        }
        val baselines = state.baselines.toMutableMap()
        fresh.forEach { result ->
            if (result.caseId !in baselines) baselines[result.caseId] = result
        }
        return EvaluationLedgerUpdate(
            state = state.copy(
                results = (state.results + fresh).takeLast(MAX_STORED_RESULTS),
                baselines = baselines,
                lastSuiteRunAtMs = nowMs
            ),
            results = fresh
        )
    }
}

fun normalizeEvaluationPrompt(value: String): String =
    value.trim().lowercase().replace(Regex("\\s+"), " ")

const val CURRENT_EVALUATION_SCHEMA_VERSION = 1
const val RUNTIME_HEALTH_CASE_ID = "builtin.runtime_health"
const val MAX_STORED_TRACES = 120
const val MAX_STORED_RESULTS = 1200
private const val SCORE_CHANGE_THRESHOLD = 0.02
