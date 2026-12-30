// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.evaluation

import android.content.Context
import com.droidance.core.agent.evaluation.EvaluationCaseDefinition
import com.droidance.core.agent.evaluation.EvaluationLedgerReducer
import com.droidance.core.agent.evaluation.EvaluationLedgerState
import com.droidance.core.agent.evaluation.TaskEvaluationResult
import com.droidance.core.agent.evaluation.TaskEvaluationTrace
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class LocalEvaluationRepository @Inject constructor(
    @ApplicationContext context: Context
) {
    private val directory = File(context.filesDir, "evaluation")
    private val ledgerFile = File(directory, "ledger.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private var cached: EvaluationLedgerState? = null

    suspend fun snapshot(): EvaluationLedgerState = mutex.withLock {
        withContext(Dispatchers.IO) { loadState() }
    }

    suspend fun recordTrace(trace: TaskEvaluationTrace): List<TaskEvaluationResult> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val update = EvaluationLedgerReducer.recordTrace(loadState(), trace, System.currentTimeMillis())
            persist(update.state)
            update.results
        }
    }

    suspend fun upsertCase(case: EvaluationCaseDefinition): EvaluationCaseDefinition = mutex.withLock {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val next = EvaluationLedgerReducer.upsertCase(loadState(), case, now)
            persist(next)
            next.cases.first { it.id == case.id.trim() }
        }
    }

    suspend fun deleteCase(caseId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(EvaluationLedgerReducer.deleteCase(loadState(), caseId))
        }
    }

    suspend fun acceptLatestAsBaseline(caseId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(EvaluationLedgerReducer.acceptLatestAsBaseline(loadState(), caseId))
        }
    }

    suspend fun reevaluateLatest(): List<TaskEvaluationResult> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val update = EvaluationLedgerReducer.reevaluateLatest(loadState(), System.currentTimeMillis())
            persist(update.state)
            update.results
        }
    }

    suspend fun exportJson(): String = mutex.withLock {
        withContext(Dispatchers.IO) { json.encodeToString(loadState()) }
    }

    suspend fun replaceFromJson(content: String): EvaluationLedgerState = mutex.withLock {
        withContext(Dispatchers.IO) {
            val decoded = json.decodeFromString<EvaluationLedgerState>(content)
            persist(decoded)
            decoded
        }
    }

    private fun loadState(): EvaluationLedgerState {
        cached?.let { return it }
        val restored = if (ledgerFile.isFile) {
            runCatching { json.decodeFromString<EvaluationLedgerState>(ledgerFile.readText()) }
                .getOrElse { EvaluationLedgerState() }
        } else {
            EvaluationLedgerState()
        }
        cached = restored
        return restored
    }

    private fun persist(state: EvaluationLedgerState) {
        directory.mkdirs()
        val temporary = File(directory, "${ledgerFile.name}.tmp")
        temporary.writeText(json.encodeToString(state))
        if (!temporary.renameTo(ledgerFile)) {
            ledgerFile.writeText(temporary.readText())
            temporary.delete()
        }
        cached = state
    }
}
