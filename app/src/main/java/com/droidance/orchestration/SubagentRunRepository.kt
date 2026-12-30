// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration

import android.content.Context
import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.orchestration.SubagentResult
import com.droidance.core.agent.orchestration.SubagentRole
import com.droidance.core.agent.orchestration.SubagentRunRecord
import com.droidance.core.agent.orchestration.SubagentRunReducer
import com.droidance.core.agent.orchestration.SubagentRunState
import com.droidance.core.agent.orchestration.SubagentRunStatus
import com.droidance.core.agent.orchestration.SubagentRunTrigger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class SubagentRunRepository @Inject constructor(
    @ApplicationContext context: Context
) {
    private val directory = File(context.filesDir, "orchestration")
    private val file = File(directory, "subagent_runs.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val _state = MutableStateFlow(loadRecovered())
    val state: StateFlow<SubagentRunState> = _state.asStateFlow()

    suspend fun start(
        scope: TurnEventScope?,
        role: SubagentRole,
        task: String,
        maxChars: Int,
        trigger: SubagentRunTrigger
    ): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val id = "sub-${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val record = SubagentRunRecord(
                id = id,
                threadId = scope?.threadId,
                turnId = scope?.turnId,
                role = role,
                trigger = trigger,
                status = SubagentRunStatus.RUNNING,
                task = task.trim(),
                maxChars = maxChars,
                startedAtMs = System.currentTimeMillis()
            )
            persist(SubagentRunReducer.start(_state.value, record))
            id
        }
    }

    fun registerJob(runId: String, job: Job) {
        activeJobs[runId] = job
    }

    fun unregisterJob(runId: String, job: Job? = null) {
        if (job == null) activeJobs.remove(runId)
        else activeJobs.remove(runId, job)
    }

    suspend fun cancel(runId: String): Boolean {
        val job = activeJobs[runId]
        if (job != null) {
            job.cancel()
            return true
        }
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val exists = _state.value.runs.any { it.id == runId }
                if (exists) {
                    persist(SubagentRunReducer.cancel(_state.value, runId, System.currentTimeMillis()))
                }
                exists
            }
        }
    }

    suspend fun succeed(runId: String, result: SubagentResult) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(SubagentRunReducer.succeed(_state.value, runId, result, System.currentTimeMillis()))
        }
    }

    suspend fun fail(
        runId: String,
        error: Throwable,
        budgetExhausted: Boolean = false
    ) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(
                SubagentRunReducer.fail(
                    state = _state.value,
                    id = runId,
                    message = error.message?.take(300) ?: error.javaClass.simpleName,
                    completedAtMs = System.currentTimeMillis(),
                    budgetExhausted = budgetExhausted
                )
            )
        }
    }

    suspend fun cancelWithReason(runId: String, reason: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(SubagentRunReducer.cancel(_state.value, runId, System.currentTimeMillis(), reason))
        }
    }

    private fun loadRecovered(): SubagentRunState {
        val loaded = if (file.isFile) {
            runCatching { json.decodeFromString<SubagentRunState>(file.readText()) }
                .getOrElse { SubagentRunState() }
        } else SubagentRunState()
        val recovered = SubagentRunReducer.recoverInterrupted(loaded, System.currentTimeMillis())
        if (recovered != loaded) {
            runCatching { writeFile(recovered) }
        }
        return recovered
    }

    private fun persist(next: SubagentRunState) {
        writeFile(next)
        _state.value = next
    }

    private fun writeFile(next: SubagentRunState) {
        directory.mkdirs()
        val temporary = File(directory, ".${file.name}.${UUID.randomUUID()}.tmp")
        Files.write(temporary.toPath(), json.encodeToString(next).toByteArray(Charsets.UTF_8))
        try {
            Files.move(
                temporary.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }
}
