// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.knowledge.device

import com.droidance.core.knowledge.memory.tokenizeMemoryQuery
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class DeviceKnowledgeKind {
    APP,
    SCREEN,
    WORKFLOW,
    ACTION,
    GOTCHA,
    TERM,
    CONTACT
}

@Serializable
enum class DeviceKnowledgeStatus {
    CANDIDATE,
    VERIFIED,
    STALE,
    ARCHIVED
}

@Serializable
data class DeviceKnowledgeRecord(
    val schemaVersion: Int = CURRENT_DEVICE_KNOWLEDGE_SCHEMA_VERSION,
    val id: String,
    val kind: DeviceKnowledgeKind,
    val title: String,
    val summary: String,
    val packageName: String? = null,
    val screenKey: String? = null,
    val facts: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val preconditions: List<String> = emptyList(),
    val pitfalls: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val deviceFingerprint: String? = null,
    val minApiLevel: Int? = null,
    val maxApiLevel: Int? = null,
    val confidence: Double = 0.5,
    val status: DeviceKnowledgeStatus = DeviceKnowledgeStatus.CANDIDATE,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val sourceRefs: List<String> = emptyList(),
    val sourceTurnId: String? = null,
    val sourceThreadId: String? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val lastUsedAtMs: Long? = null,
    val lastVerifiedAtMs: Long? = null,
    val reviewNote: String? = null,
    val reviewedAtMs: Long? = null,
    /** Installed app version observed when a workflow playbook was recorded. */
    val appVersion: String? = null
) {
    init {
        require(schemaVersion == CURRENT_DEVICE_KNOWLEDGE_SCHEMA_VERSION) {
            "Unsupported device knowledge schema version: $schemaVersion"
        }
        require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,95}"))) {
            "Device knowledge id is invalid"
        }
        require(title.isNotBlank()) { "Device knowledge title cannot be blank" }
        require(summary.isNotBlank()) { "Device knowledge summary cannot be blank" }
        require(packageName == null || packageName.matches(PACKAGE_NAME_REGEX)) {
            "Device knowledge packageName is invalid"
        }
        require(confidence.isFinite() && confidence in 0.0..1.0) {
            "Device knowledge confidence must be between 0 and 1"
        }
        require(successCount >= 0 && failureCount >= 0) {
            "Device knowledge outcome counts cannot be negative"
        }
        require(minApiLevel == null || minApiLevel >= 1) { "minApiLevel must be positive" }
        require(maxApiLevel == null || maxApiLevel >= 1) { "maxApiLevel must be positive" }
        require(minApiLevel == null || maxApiLevel == null || minApiLevel <= maxApiLevel) {
            "minApiLevel cannot exceed maxApiLevel"
        }
        require(createdAtMs >= 0L && updatedAtMs >= 0L) {
            "Device knowledge timestamps cannot be negative"
        }
        require(reviewNote == null || reviewNote.length <= 300) {
            "Device knowledge review note is too long"
        }
        require(reviewedAtMs == null || reviewedAtMs >= 0L) {
            "Device knowledge reviewedAtMs cannot be negative"
        }
        require(appVersion == null || appVersion.length <= 120) {
            "Device knowledge appVersion is too long"
        }
    }

    companion object {
        private val PACKAGE_NAME_REGEX = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
    }
}

@Serializable
data class DeviceKnowledgeState(
    val schemaVersion: Int = CURRENT_DEVICE_KNOWLEDGE_SCHEMA_VERSION,
    val records: List<DeviceKnowledgeRecord> = emptyList(),
    val retrievals: List<DeviceKnowledgeRetrieval> = emptyList()
) {
    init {
        require(schemaVersion == CURRENT_DEVICE_KNOWLEDGE_SCHEMA_VERSION) {
            "Unsupported device knowledge state schema version: $schemaVersion"
        }
        require(records.map(DeviceKnowledgeRecord::id).distinct().size == records.size) {
            "Device knowledge ids must be unique"
        }
        require(retrievals.map(DeviceKnowledgeRetrieval::id).distinct().size == retrievals.size) {
            "Device knowledge retrieval ids must be unique"
        }
    }
}

@Serializable
data class DeviceKnowledgeRetrieval(
    val id: String,
    val threadId: String,
    val turnId: String,
    val queryHash: String,
    val packageName: String? = null,
    val hitIds: List<String>,
    val renderedChars: Int,
    val createdAtMs: Long
) {
    init {
        require(id.isNotBlank()) { "Device knowledge retrieval id cannot be blank" }
        require(threadId.isNotBlank() && turnId.isNotBlank()) {
            "Device knowledge retrieval scope cannot be blank"
        }
        require(queryHash.matches(Regex("[0-9a-f]{64}"))) {
            "Device knowledge queryHash must be SHA-256"
        }
        require(hitIds.all(String::isNotBlank)) {
            "Device knowledge hit ids cannot be blank"
        }
        require(renderedChars >= 0) { "Device knowledge renderedChars cannot be negative" }
        require(createdAtMs >= 0L) { "Device knowledge createdAtMs cannot be negative" }
    }
}

data class DeviceKnowledgeContext(
    val deviceFingerprint: String? = null,
    val apiLevel: Int? = null,
    val packageName: String? = null
)

data class ScoredDeviceKnowledge(
    val record: DeviceKnowledgeRecord,
    val score: Double,
    val matchedTerms: List<String>
)

data class RenderedDeviceKnowledgeContext(
    val text: String,
    val included: List<ScoredDeviceKnowledge>
)

data class TaskKnowledgeEvidence(
    val threadId: String,
    val turnId: String,
    val userRequest: String,
    val assistantReply: String,
    val terminalStatus: String,
    val verifiedTools: List<String>,
    val failedTools: List<String>,
    val runtimeHealthPassed: Boolean,
    val deviceFingerprint: String?,
    val packageName: String?,
    val recordedAtMs: Long
) {
    init {
        require(threadId.isNotBlank() && turnId.isNotBlank()) {
            "Task knowledge evidence scope cannot be blank"
        }
        require(userRequest.isNotBlank()) { "Task knowledge userRequest cannot be blank" }
        require(recordedAtMs >= 0L) { "Task knowledge recordedAtMs cannot be negative" }
    }
}

data class DeviceKnowledgeDistillationResult(
    val state: DeviceKnowledgeState,
    val candidateId: String?,
    val usageUpdatedIds: List<String>
)

object DeviceKnowledgeRanker {
    fun search(
        records: List<DeviceKnowledgeRecord>,
        query: String,
        context: DeviceKnowledgeContext,
        limit: Int = 6
    ): List<ScoredDeviceKnowledge> {
        val max = limit.coerceIn(1, 20)
        val queryTokens = tokenizeMemoryQuery(query.take(2_000)).toSet()
        val packageHint = context.packageName?.takeIf(String::isNotBlank)
        return records.asSequence()
            .filter { it.status != DeviceKnowledgeStatus.ARCHIVED }
            .filter { applicable(it, context) }
            .mapNotNull { record ->
                score(record, queryTokens, packageHint)
            }
            .sortedWith(
                compareByDescending<ScoredDeviceKnowledge> { it.score }
                    .thenByDescending { it.record.confidence }
                    .thenByDescending { it.record.updatedAtMs }
                    .thenBy { it.record.id }
            )
            .take(max)
            .toList()
    }

    private fun applicable(record: DeviceKnowledgeRecord, context: DeviceKnowledgeContext): Boolean {
        if (record.deviceFingerprint != null && context.deviceFingerprint != null &&
            !record.deviceFingerprint.equals(context.deviceFingerprint, ignoreCase = true)
        ) {
            return false
        }
        val api = context.apiLevel
        if (api != null) {
            if (record.minApiLevel != null && api < record.minApiLevel) return false
            if (record.maxApiLevel != null && api > record.maxApiLevel) return false
        }
        return true
    }

    private fun score(
        record: DeviceKnowledgeRecord,
        queryTokens: Set<String>,
        packageHint: String?
    ): ScoredDeviceKnowledge? {
        val weightedFields = buildList {
            add(record.title to 8.0)
            add(record.summary to 4.0)
            record.packageName?.let { add(it to 7.0) }
            record.screenKey?.let { add(it to 6.0) }
            add(record.tags.joinToString(" ") to 5.0)
            add(record.facts.joinToString(" ") to 3.0)
            add(record.steps.joinToString(" ") to 3.0)
            add(record.pitfalls.joinToString(" ") to 3.0)
        }
        val matched = linkedSetOf<String>()
        var lexicalScore = 0.0
        weightedFields.forEach { (text, weight) ->
            val tokens = tokenizeMemoryQuery(text)
            tokens.filter { it in queryTokens }.forEach { token ->
                if (matched.add(token)) lexicalScore += weight
            }
        }
        val packageMatch = packageHint != null &&
            (record.packageName == null || record.packageName.equals(packageHint, ignoreCase = true))
        val exactPackage = packageHint != null && record.packageName.equals(packageHint, ignoreCase = true)
        if (exactPackage) lexicalScore += 10.0
        if (queryTokens.isEmpty() && !packageMatch) return null
        if (matched.isEmpty() && !packageMatch) return null
        val statusFactor = when (record.status) {
            DeviceKnowledgeStatus.VERIFIED -> 1.15
            DeviceKnowledgeStatus.CANDIDATE -> 1.0
            DeviceKnowledgeStatus.STALE -> 0.55
            DeviceKnowledgeStatus.ARCHIVED -> return null
        }
        val feedbackFactor = 1.0 + ((record.successCount.coerceAtMost(10) -
            record.failureCount.coerceAtMost(10)) * 0.02)
        val confidenceFactor = 0.65 + record.confidence * 0.35
        val finalScore = ((lexicalScore * statusFactor * feedbackFactor * confidenceFactor) * 100.0)
            .roundToInt() / 100.0
        return ScoredDeviceKnowledge(record, finalScore, matched.toList())
    }
}

object DeviceKnowledgeReducer {
    fun upsert(
        state: DeviceKnowledgeState,
        candidate: DeviceKnowledgeRecord,
        nowMs: Long
    ): DeviceKnowledgeState {
        val normalized = normalize(candidate, nowMs)
        val duplicate = state.records.firstOrNull { existing ->
            existing.id != normalized.id && naturalKey(existing) == naturalKey(normalized)
        }
        val merged = if (duplicate == null) normalized else normalized.copy(
            id = duplicate.id,
            facts = (duplicate.facts + normalized.facts).distinct(),
            steps = if (normalized.steps.isEmpty()) duplicate.steps else normalized.steps,
            preconditions = (duplicate.preconditions + normalized.preconditions).distinct(),
            pitfalls = (duplicate.pitfalls + normalized.pitfalls).distinct(),
            tags = (duplicate.tags + normalized.tags).distinct(),
            sourceRefs = (duplicate.sourceRefs + normalized.sourceRefs).distinct(),
            confidence = maxOf(duplicate.confidence, normalized.confidence),
            status = if (duplicate.status == DeviceKnowledgeStatus.VERIFIED ||
                normalized.status == DeviceKnowledgeStatus.VERIFIED
            ) DeviceKnowledgeStatus.VERIFIED else normalized.status,
            successCount = maxOf(duplicate.successCount, normalized.successCount),
            failureCount = maxOf(duplicate.failureCount, normalized.failureCount),
            createdAtMs = duplicate.createdAtMs,
            lastVerifiedAtMs = normalized.lastVerifiedAtMs ?: duplicate.lastVerifiedAtMs,
            lastUsedAtMs = normalized.lastUsedAtMs ?: duplicate.lastUsedAtMs,
            reviewNote = normalized.reviewNote ?: duplicate.reviewNote,
            reviewedAtMs = normalized.reviewedAtMs ?: duplicate.reviewedAtMs
        )
        val removedId = duplicate?.id ?: normalized.id
        return state.copy(
            records = (state.records.filterNot { it.id == removedId } + merged)
                .sortedWith(compareByDescending<DeviceKnowledgeRecord> { it.updatedAtMs }.thenBy { it.id })
        )
    }

    fun verify(
        state: DeviceKnowledgeState,
        id: String,
        evidenceRefs: List<String>,
        nowMs: Long
    ): DeviceKnowledgeState = update(state, id) { record ->
        record.copy(
            status = DeviceKnowledgeStatus.VERIFIED,
            confidence = maxOf(record.confidence, 0.9),
            sourceRefs = (record.sourceRefs + evidenceRefs).filter(String::isNotBlank).distinct(),
            lastVerifiedAtMs = nowMs,
            reviewNote = null,
            reviewedAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }

    fun markStale(
        state: DeviceKnowledgeState,
        id: String,
        nowMs: Long,
        note: String? = null
    ): DeviceKnowledgeState =
        update(state, id) { record ->
            record.copy(
                status = DeviceKnowledgeStatus.STALE,
                reviewNote = note?.trim()?.takeIf(String::isNotBlank)?.take(300),
                reviewedAtMs = nowMs,
                updatedAtMs = nowMs
            )
        }

    fun archive(
        state: DeviceKnowledgeState,
        id: String,
        nowMs: Long,
        note: String? = null
    ): DeviceKnowledgeState =
        update(state, id) { record ->
            record.copy(
                status = DeviceKnowledgeStatus.ARCHIVED,
                reviewNote = note?.trim()?.takeIf(String::isNotBlank)?.take(300),
                reviewedAtMs = nowMs,
                updatedAtMs = nowMs
            )
        }

    fun reject(
        state: DeviceKnowledgeState,
        id: String,
        reason: String,
        nowMs: Long
    ): DeviceKnowledgeState = update(state, id) { record ->
        record.copy(
            status = DeviceKnowledgeStatus.ARCHIVED,
            confidence = minOf(record.confidence, 0.2),
            reviewNote = reason.trim().take(300).ifBlank { "Rejected during review" },
            reviewedAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }

    fun merge(
        state: DeviceKnowledgeState,
        sourceId: String,
        targetId: String,
        nowMs: Long
    ): DeviceKnowledgeState {
        require(sourceId != targetId) { "Cannot merge a knowledge entry into itself" }
        val source = state.records.firstOrNull { it.id == sourceId } ?: return state
        val target = state.records.firstOrNull { it.id == targetId } ?: return state
        val merged = target.copy(
            summary = target.summary.ifBlank { source.summary },
            facts = (target.facts + source.facts).distinct(),
            steps = (target.steps + source.steps).distinct(),
            preconditions = (target.preconditions + source.preconditions).distinct(),
            pitfalls = (target.pitfalls + source.pitfalls).distinct(),
            tags = (target.tags + source.tags).distinct(),
            sourceRefs = (target.sourceRefs + source.sourceRefs).distinct(),
            confidence = maxOf(target.confidence, source.confidence),
            status = when {
                target.status == DeviceKnowledgeStatus.ARCHIVED -> source.status
                source.status == DeviceKnowledgeStatus.VERIFIED -> DeviceKnowledgeStatus.VERIFIED
                else -> target.status
            },
            successCount = target.successCount + source.successCount,
            failureCount = target.failureCount + source.failureCount,
            createdAtMs = minOf(target.createdAtMs, source.createdAtMs),
            updatedAtMs = nowMs,
            lastUsedAtMs = listOfNotNull(target.lastUsedAtMs, source.lastUsedAtMs).maxOrNull(),
            lastVerifiedAtMs = listOfNotNull(target.lastVerifiedAtMs, source.lastVerifiedAtMs).maxOrNull(),
            reviewNote = target.reviewNote ?: source.reviewNote,
            reviewedAtMs = listOfNotNull(target.reviewedAtMs, source.reviewedAtMs).maxOrNull()
        )
        return state.copy(
            records = (state.records.filterNot { it.id == sourceId || it.id == targetId } + merged)
                .sortedWith(compareByDescending<DeviceKnowledgeRecord> { it.updatedAtMs }.thenBy { it.id })
        )
    }

    fun recordUsage(
        state: DeviceKnowledgeState,
        id: String,
        succeeded: Boolean,
        nowMs: Long
    ): DeviceKnowledgeState = update(state, id) { record ->
        val successes = record.successCount + if (succeeded) 1 else 0
        val failures = record.failureCount + if (succeeded) 0 else 1
        val total = successes + failures
        val observedConfidence = (successes + 1.0) / (total + 2.0)
        val promoted = record.status == DeviceKnowledgeStatus.CANDIDATE &&
            successes >= 2 && failures == 0
        val nextConfidence = if (record.status == DeviceKnowledgeStatus.VERIFIED) {
            if (succeeded) maxOf(record.confidence, observedConfidence)
            else minOf(record.confidence, observedConfidence)
        } else {
            observedConfidence
        }
        record.copy(
            successCount = successes,
            failureCount = failures,
            confidence = nextConfidence.coerceIn(0.05, 0.99),
            status = when {
                failures >= 3 && failures > successes -> DeviceKnowledgeStatus.STALE
                promoted -> DeviceKnowledgeStatus.VERIFIED
                else -> record.status
            },
            lastVerifiedAtMs = if (promoted) nowMs else record.lastVerifiedAtMs,
            lastUsedAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }

    fun delete(state: DeviceKnowledgeState, id: String): DeviceKnowledgeState =
        state.copy(records = state.records.filterNot { it.id == id })

    fun recordRetrieval(
        state: DeviceKnowledgeState,
        retrieval: DeviceKnowledgeRetrieval
    ): DeviceKnowledgeState = state.copy(
        retrievals = (state.retrievals.filterNot { it.id == retrieval.id } + retrieval)
            .takeLast(MAX_STORED_KNOWLEDGE_RETRIEVALS)
    )

    private fun update(
        state: DeviceKnowledgeState,
        id: String,
        transform: (DeviceKnowledgeRecord) -> DeviceKnowledgeRecord
    ): DeviceKnowledgeState = state.copy(
        records = state.records.map { if (it.id == id) transform(it) else it }
            .sortedWith(compareByDescending<DeviceKnowledgeRecord> { it.updatedAtMs }.thenBy { it.id })
    )

    private fun normalize(record: DeviceKnowledgeRecord, nowMs: Long): DeviceKnowledgeRecord =
        record.copy(
            id = record.id.trim(),
            title = record.title.trim(),
            summary = record.summary.trim(),
            packageName = record.packageName?.trim()?.takeIf(String::isNotBlank),
            screenKey = record.screenKey?.trim()?.takeIf(String::isNotBlank),
            appVersion = record.appVersion?.trim()?.takeIf(String::isNotBlank),
            facts = record.facts.map(String::trim).filter(String::isNotBlank).distinct(),
            steps = record.steps.map(String::trim).filter(String::isNotBlank),
            preconditions = record.preconditions.map(String::trim).filter(String::isNotBlank).distinct(),
            pitfalls = record.pitfalls.map(String::trim).filter(String::isNotBlank).distinct(),
            tags = record.tags.map(String::lowercase).map(String::trim).filter(String::isNotBlank).distinct(),
            sourceRefs = record.sourceRefs.map(String::trim).filter(String::isNotBlank).distinct(),
            createdAtMs = record.createdAtMs.takeIf { it > 0L } ?: nowMs,
            updatedAtMs = nowMs
        )

    private fun naturalKey(record: DeviceKnowledgeRecord): String = listOf(
        record.kind.name,
        record.packageName?.lowercase().orEmpty(),
        record.screenKey?.lowercase().orEmpty(),
        record.title.lowercase().replace(Regex("\\s+"), " ")
    ).joinToString("\u0000")
}

object DeviceKnowledgeDistiller {
    private val actionableDeviceTools = setOf(
        "android_act",
        "screen_act",
        "shell",
        "read_notifications",
        "click_notification",
        "dismiss_notification",
        "manage_app_takeover",
        "automation"
    )
    private val packageRegex = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    fun apply(
        state: DeviceKnowledgeState,
        evidence: TaskKnowledgeEvidence
    ): DeviceKnowledgeDistillationResult {
        val success = evidence.terminalStatus.lowercase() in setOf("done", "direct_reply") &&
            evidence.runtimeHealthPassed
        var next = state
        val updatedUsage = linkedSetOf<String>()
        val retrieval = state.retrievals.lastOrNull {
            it.threadId == evidence.threadId && it.turnId == evidence.turnId
        }
        retrieval?.hitIds?.forEach { id ->
            if (next.records.any { it.id == id }) {
                next = DeviceKnowledgeReducer.recordUsage(next, id, success, evidence.recordedAtMs)
                updatedUsage += id
            }
        }

        val verifiedActionable = evidence.verifiedTools.filter { it in actionableDeviceTools }.distinct()
        val failedActionable = evidence.failedTools.filter { it in actionableDeviceTools }.distinct()
        if (!success || verifiedActionable.isEmpty() || evidence.assistantReply.isBlank()) {
            return DeviceKnowledgeDistillationResult(next, null, updatedUsage.toList())
        }
        val normalizedPrompt = normalizeKnowledgeText(evidence.userRequest).take(500)
        val title = distillTitle(evidence.userRequest)
        val summary = distillSummary(evidence.assistantReply)
        val packageName = evidence.packageName?.takeIf(packageRegex::matches)
            ?: packageRegex.find(evidence.userRequest)?.value
        val id = "task-" + sha256(normalizedPrompt).take(20)
        val candidate = DeviceKnowledgeRecord(
            id = id,
            kind = if (failedActionable.isEmpty()) {
                DeviceKnowledgeKind.WORKFLOW
            } else {
                DeviceKnowledgeKind.GOTCHA
            },
            title = title,
            summary = summary,
            packageName = packageName,
            facts = listOf(
                "Successful terminal status: ${evidence.terminalStatus.lowercase()}",
                "Verified tool sequence: ${verifiedActionable.joinToString(" -> ")}"
            ),
            steps = verifiedActionable.mapIndexed { index, tool ->
                "${index + 1}. Use $tool with a fresh observation before relying on its effect."
            },
            pitfalls = if (failedActionable.isEmpty()) emptyList() else listOf(
                "The successful run recovered from failed or unverified calls: ${failedActionable.joinToString()}. Recheck current state before reuse."
            ),
            tags = (tokenizeMemoryQuery(evidence.userRequest) + verifiedActionable)
                .map(String::lowercase)
                .distinct()
                .take(12),
            deviceFingerprint = evidence.deviceFingerprint?.takeIf(String::isNotBlank),
            confidence = if (failedActionable.isEmpty()) 0.55 else 0.4,
            status = DeviceKnowledgeStatus.CANDIDATE,
            sourceRefs = listOf(
                "thread:${evidence.threadId}",
                "turn:${evidence.turnId}",
                "trace:${evidence.threadId}:${evidence.turnId}"
            ),
            sourceTurnId = evidence.turnId,
            sourceThreadId = evidence.threadId,
            createdAtMs = evidence.recordedAtMs,
            updatedAtMs = evidence.recordedAtMs
        )
        next = DeviceKnowledgeReducer.upsert(next, candidate, evidence.recordedAtMs)
        val resolvedId = next.records.firstOrNull { it.id == id }?.id
            ?: next.records.firstOrNull {
                it.title.equals(title, ignoreCase = true) &&
                    it.packageName == packageName &&
                    it.kind == candidate.kind
            }?.id
        return DeviceKnowledgeDistillationResult(next, resolvedId, updatedUsage.toList())
    }

    private fun normalizeKnowledgeText(value: String): String =
        value.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim()

    private fun distillTitle(request: String): String {
        val clean = normalizeKnowledgeText(request).ifBlank { "Device workflow" }
        return if (clean.length <= 64) clean else clean.take(63) + "…"
    }

    private fun distillSummary(reply: String): String {
        val clean = normalizeKnowledgeText(reply).ifBlank { "Task completed successfully." }
        return if (clean.length <= 280) clean else clean.take(279) + "…"
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

object DeviceKnowledgeContextRenderer {
    fun render(
        hits: List<ScoredDeviceKnowledge>,
        maxChars: Int,
        maxItems: Int = 4
    ): RenderedDeviceKnowledgeContext {
        val budget = maxChars.coerceIn(0, 8_000)
        val limit = maxItems.coerceIn(0, 12)
        if (budget == 0 || limit == 0 || hits.isEmpty()) {
            return RenderedDeviceKnowledgeContext("", emptyList())
        }
        val opening = "<device_knowledge_context trust=\"historical_reference\" verify_before_use=\"true\">\n"
            .take(budget)
        val closing = "\n</device_knowledge_context>"
        if (opening.length + closing.length >= budget) {
            return RenderedDeviceKnowledgeContext(opening.trimEnd(), emptyList())
        }
        val bodyBudget = budget - opening.length - closing.length
        val body = StringBuilder()
        val included = mutableListOf<ScoredDeviceKnowledge>()
        hits.take(limit).forEachIndexed { index, hit ->
            val line = renderHit(index + 1, hit.record)
            val separator = if (body.isEmpty()) "" else "\n"
            if (body.length + separator.length + line.length <= bodyBudget) {
                body.append(separator).append(line)
                included += hit
            } else if (included.isEmpty()) {
                val remaining = bodyBudget - separator.length
                if (remaining > 12) {
                    body.append(separator).append(line.take(remaining - 1).trimEnd()).append('…')
                    included += hit
                }
            }
        }
        if (included.isEmpty()) {
            return RenderedDeviceKnowledgeContext("", emptyList())
        }
        return RenderedDeviceKnowledgeContext(
            text = opening + body + closing,
            included = included
        )
    }

    private fun renderHit(rank: Int, record: DeviceKnowledgeRecord): String {
        fun clean(value: String, max: Int): String = value
            .replace(Regex("[\\p{Cntrl}\\s]+"), " ")
            .replace("<", "‹")
            .replace(">", "›")
            .trim()
            .let { if (it.length <= max) it else it.take((max - 1).coerceAtLeast(0)) + "…" }
        val scope = buildList {
            record.packageName?.let { add("pkg=$it") }
            record.screenKey?.let { add("screen=$it") }
            record.deviceFingerprint?.let { add("device=$it") }
            record.minApiLevel?.let { add("api>=$it") }
            record.maxApiLevel?.let { add("api<=$it") }
        }.joinToString(" ")
        val sections = buildList {
            add("${rank}. [${record.status.name} c=${"%.2f".format(record.confidence)}] ${clean(record.title, 90)}: ${clean(record.summary, 240)}")
            if (scope.isNotBlank()) add("Scope: $scope")
            if (record.preconditions.isNotEmpty()) {
                add("Preconditions: " + record.preconditions.take(3).joinToString("; ") { clean(it, 100) })
            }
            if (record.steps.isNotEmpty()) {
                add("Steps: " + record.steps.take(6).mapIndexed { idx, step -> "${idx + 1}. ${clean(step, 120)}" }.joinToString("; "))
            }
            if (record.pitfalls.isNotEmpty()) {
                add("Pitfalls: " + record.pitfalls.take(3).joinToString("; ") { clean(it, 100) })
            }
            if (record.facts.isNotEmpty()) {
                add("Facts: " + record.facts.take(4).joinToString("; ") { clean(it, 100) })
            }
        }
        return sections.joinToString(" | ")
    }
}

const val CURRENT_DEVICE_KNOWLEDGE_SCHEMA_VERSION = 1
const val MAX_STORED_KNOWLEDGE_RETRIEVALS = 500
