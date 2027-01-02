// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent

import com.droidance.core.agent.DEFAULT_IDEMPOTENCY_TTL_MS
import com.droidance.core.agent.IdempotencyDecision
import com.droidance.core.agent.IdempotencyDocument
import com.droidance.core.agent.IdempotencyReducer
import com.droidance.memory.MarkdownFileManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Persistent operation ledger for externally visible writes. Entries are scoped by the caller:
 * ordinary tool calls use their Turn id, while explicit effect_key/idempotency_key values span Turns.
 */
@Singleton
class DurableIdempotencyLedger @Inject constructor(
    private val fileManager: MarkdownFileManager
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()

    fun reserve(
        toolName: String,
        arguments: String,
        scope: String,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_IDEMPOTENCY_TTL_MS
    ): IdempotencyDecision = synchronized(lock) {
        val (next, decision) = IdempotencyReducer.begin(load(), toolName, arguments, scope, nowMs, ttlMs)
        if (decision is IdempotencyDecision.Allowed) persist(next)
        decision
    }

    fun complete(
        fingerprint: String,
        summary: String,
        nowMs: Long = System.currentTimeMillis()
    ) = synchronized(lock) {
        persist(IdempotencyReducer.complete(load(), fingerprint, summary, nowMs))
    }

    fun release(fingerprint: String) = synchronized(lock) {
        persist(IdempotencyReducer.release(load(), fingerprint))
    }

    private fun load(): IdempotencyDocument {
        val raw = fileManager.readFile(FILE_PATH).orEmpty()
        if (raw.isBlank()) return IdempotencyDocument()
        return json.decodeFromString<IdempotencyDocument>(raw)
    }

    private fun persist(document: IdempotencyDocument) {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
    }

    private companion object {
        const val FILE_PATH = "global/idempotency.json"
    }
}
