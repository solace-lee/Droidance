// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.knowledge

import android.content.Context
import android.os.Build
import android.os.Bundle
import com.droidance.core.knowledge.device.DeviceKnowledgeContext
import com.droidance.core.knowledge.device.DeviceKnowledgeContextRenderer
import com.droidance.core.knowledge.device.DeviceKnowledgeContacts
import com.droidance.core.knowledge.device.DeviceKnowledgeDistiller
import com.droidance.core.knowledge.device.DeviceKnowledgeDistillationResult
import com.droidance.core.knowledge.device.DeviceKnowledgeKind
import com.droidance.core.knowledge.device.DeviceKnowledgeRanker
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.core.knowledge.device.DeviceKnowledgeReducer
import com.droidance.core.knowledge.device.DeviceKnowledgeRetrieval
import com.droidance.core.knowledge.device.DeviceKnowledgeState
import com.droidance.core.knowledge.device.ScoredDeviceKnowledge
import com.droidance.core.knowledge.device.TaskKnowledgeEvidence
import com.droidance.core.agent.evaluation.TaskEvaluationTrace
import com.droidance.runtime.RuntimeProcessClient
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

data class TaskDeviceKnowledgeContext(
    val text: String,
    val hitIds: List<String>,
    val queryHash: String
)

data class DeviceKnowledgeImportResult(
    val records: List<DeviceKnowledgeRecord>,
    val archivedCount: Int
)

@Singleton
class LocalDeviceKnowledgeRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>? = null
) {
    private val directory = File(context.filesDir, "knowledge")
    private val knowledgeFile = File(directory, "device_knowledge.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(loadStateFromDisk())
    val state: StateFlow<DeviceKnowledgeState> = _state.asStateFlow()
    private val remote
        get() = runtimeClient?.get()?.takeIf {
            !it.isOwner && it.managedStorageEnabled
        }

    fun currentContext(packageName: String? = null): DeviceKnowledgeContext =
        DeviceKnowledgeContext(
            deviceFingerprint = "${Build.MANUFACTURER.lowercase()}/${Build.MODEL.lowercase()}/api${Build.VERSION.SDK_INT}",
            apiLevel = Build.VERSION.SDK_INT,
            packageName = packageName?.takeIf(String::isNotBlank)
        )

    fun search(
        query: String,
        packageName: String? = null,
        limit: Int = 6
    ): List<ScoredDeviceKnowledge> = DeviceKnowledgeRanker.search(
        records = _state.value.records,
        query = query,
        context = currentContext(packageName),
        limit = limit
    )

    suspend fun retrieveForTask(
        threadId: String,
        turnId: String,
        query: String,
        packageName: String? = null,
        maxItems: Int = 4,
        maxChars: Int = 1600,
        minScore: Double = 20.0
    ): TaskDeviceKnowledgeContext = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = _state.value
            val hits = DeviceKnowledgeRanker.search(
                records = current.records,
                query = query,
                context = currentContext(packageName),
                limit = maxItems
            ).filter { it.score >= minScore }
            val rendered = DeviceKnowledgeContextRenderer.render(hits, maxChars, maxItems)
            val queryHash = sha256(query.trim().lowercase().replace(Regex("\\s+"), " "))
            if (rendered.included.isNotEmpty()) {
                val retrieval = DeviceKnowledgeRetrieval(
                    id = "$threadId:$turnId",
                    threadId = threadId,
                    turnId = turnId,
                    queryHash = queryHash,
                    packageName = packageName,
                    hitIds = rendered.included.map { it.record.id },
                    renderedChars = rendered.text.length,
                    createdAtMs = System.currentTimeMillis()
                )
                persist(DeviceKnowledgeReducer.recordRetrieval(current, retrieval))
            }
            TaskDeviceKnowledgeContext(
                text = rendered.text,
                hitIds = rendered.included.map { it.record.id },
                queryHash = queryHash
            )
        }
    }

    suspend fun upsert(record: DeviceKnowledgeRecord): DeviceKnowledgeRecord = mutex.withLock {
        remote?.let { client ->
            val response = client.command("knowledge", Bundle().apply {
                putString("operation", "upsert")
                putString("record", json.encodeToString(record))
            })
            applyRemoteState(response)
            return@withLock json.decodeFromString<DeviceKnowledgeRecord>(
                requireNotNull(response.getString("record"))
            )
        }
        withContext(Dispatchers.IO) {
            val normalizedTitle = record.title.trim()
            val normalizedPackage = record.packageName?.trim()?.takeIf(String::isNotBlank)
            val next = DeviceKnowledgeReducer.upsert(_state.value, record, System.currentTimeMillis())
            persist(next)
            next.records.firstOrNull {
                it.id == record.id ||
                    (it.kind == record.kind &&
                        it.title.equals(normalizedTitle, ignoreCase = true) &&
                        it.packageName == normalizedPackage)
            }
                ?: error("DEVICE_KNOWLEDGE_UPSERT_FAILED")
        }
    }

    suspend fun importContacts(records: List<DeviceKnowledgeRecord>): DeviceKnowledgeImportResult = mutex.withLock {
        val normalized = records.map { record ->
            require(record.kind == DeviceKnowledgeKind.CONTACT) {
                "Only CONTACT records can be imported through contact import"
            }
            record
        }.distinctBy(DeviceKnowledgeRecord::id)
        remote?.let { client ->
            val response = client.command("knowledge", Bundle().apply {
                putString("operation", "import_contacts")
                putString("records", json.encodeToString(normalized))
            })
            val state = applyRemoteState(response)
            val ids = normalized.mapTo(mutableSetOf(), DeviceKnowledgeRecord::id)
            return@withLock DeviceKnowledgeImportResult(
                records = state.records.filter { it.id in ids },
                archivedCount = response.getInt("archived")
            )
        }
        withContext(Dispatchers.IO) {
            if (normalized.isEmpty()) return@withContext DeviceKnowledgeImportResult(emptyList(), 0)
            val now = System.currentTimeMillis()
            var next = _state.value
            normalized.forEach { record ->
                next = DeviceKnowledgeReducer.upsert(next, record, now)
            }
            val importedIds = normalized.mapTo(mutableSetOf(), DeviceKnowledgeRecord::id)
            val staleIds = next.records.asSequence()
                .filter {
                    it.kind == DeviceKnowledgeKind.CONTACT &&
                        DeviceKnowledgeContacts.SOURCE_REF in it.sourceRefs &&
                        it.id !in importedIds &&
                        it.status != com.droidance.core.knowledge.device.DeviceKnowledgeStatus.ARCHIVED
                }
                .map(DeviceKnowledgeRecord::id)
                .toSet()
            if (staleIds.isNotEmpty()) {
                next = next.copy(records = next.records.map { record ->
                    if (record.id in staleIds) record.copy(
                        status = com.droidance.core.knowledge.device.DeviceKnowledgeStatus.ARCHIVED,
                        reviewNote = "Contact no longer present on device",
                        reviewedAtMs = now,
                        updatedAtMs = now
                    ) else record
                })
            }
            if (next != _state.value) persist(next)
            val saved = next.records.filter { it.id in importedIds }
            DeviceKnowledgeImportResult(saved, staleIds.size)
        }
    }

    suspend fun finalizeTaskKnowledge(
        trace: TaskEvaluationTrace,
        runtimeHealthPassed: Boolean,
        packageName: String? = null
    ): DeviceKnowledgeDistillationResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val evidence = TaskKnowledgeEvidence(
                threadId = trace.threadId,
                turnId = trace.turnId,
                userRequest = trace.userRequest,
                assistantReply = trace.assistantReply,
                terminalStatus = trace.terminalStatus,
                verifiedTools = trace.tools.filter { it.verifiedSuccess }.map { it.name },
                failedTools = trace.tools.filterNot { it.verifiedSuccess }.map { it.name },
                runtimeHealthPassed = runtimeHealthPassed,
                deviceFingerprint = currentContext().deviceFingerprint,
                packageName = packageName,
                recordedAtMs = System.currentTimeMillis()
            )
            val result = DeviceKnowledgeDistiller.apply(_state.value, evidence)
            if (result.state != _state.value) persist(result.state)
            result
        }
    }

    suspend fun verify(id: String, evidenceRefs: List<String>) = mutate("verify", Bundle().apply {
        putString("id", id)
        putStringArrayList("evidence_refs", ArrayList(evidenceRefs))
    }) { state ->
        DeviceKnowledgeReducer.verify(state, id, evidenceRefs, System.currentTimeMillis())
    }

    suspend fun verifyAll(ids: Collection<String>, evidenceRefs: List<String>) = mutate("verify_all", Bundle().apply {
        putStringArrayList("ids", ArrayList(ids))
        putStringArrayList("evidence_refs", ArrayList(evidenceRefs))
    }) { state ->
        ids.distinct().fold(state) { current, id ->
            DeviceKnowledgeReducer.verify(current, id, evidenceRefs, System.currentTimeMillis())
        }
    }

    suspend fun markStale(id: String, note: String? = null) = mutate("mark_stale", Bundle().apply {
        putString("id", id)
        putString("note", note)
    }) { state ->
        DeviceKnowledgeReducer.markStale(state, id, System.currentTimeMillis(), note)
    }

    suspend fun archive(id: String, note: String? = null) = mutate("archive", Bundle().apply {
        putString("id", id)
        putString("note", note)
    }) { state ->
        DeviceKnowledgeReducer.archive(state, id, System.currentTimeMillis(), note)
    }

    suspend fun reject(id: String, reason: String) = mutate("reject", Bundle().apply {
        putString("id", id)
        putString("reason", reason)
    }) { state ->
        DeviceKnowledgeReducer.reject(state, id, reason, System.currentTimeMillis())
    }

    suspend fun merge(sourceId: String, targetId: String) = mutate("merge", Bundle().apply {
        putString("source_id", sourceId)
        putString("target_id", targetId)
    }) { state ->
        DeviceKnowledgeReducer.merge(state, sourceId, targetId, System.currentTimeMillis())
    }

    suspend fun recordUsage(id: String, succeeded: Boolean) = mutate("record_usage", Bundle().apply {
        putString("id", id)
        putBoolean("succeeded", succeeded)
    }) { state ->
        DeviceKnowledgeReducer.recordUsage(state, id, succeeded, System.currentTimeMillis())
    }

    suspend fun delete(id: String) = mutate("delete", Bundle().apply {
        putString("id", id)
    }) { state ->
        DeviceKnowledgeReducer.delete(state, id)
    }

    suspend fun refresh() = mutex.withLock {
        remote?.let { client ->
            applyRemoteState(client.command("knowledge", Bundle().apply {
                putString("operation", "snapshot")
            }))
            return@withLock
        }
        withContext(Dispatchers.IO) {
            _state.value = loadStateFromDisk()
        }
    }

    suspend fun clearAll() = mutex.withLock {
        remote?.let { client ->
            applyRemoteState(client.command("knowledge", Bundle().apply {
                putString("operation", "clear")
            }))
            return@withLock
        }
        withContext(Dispatchers.IO) {
            persist(DeviceKnowledgeState())
        }
    }

    suspend fun exportJson(): String {
        remote?.let { client ->
            return requireNotNull(client.command("knowledge", Bundle().apply {
                putString("operation", "export")
            }).getString("state"))
        }
        return mutex.withLock {
            withContext(Dispatchers.IO) { json.encodeToString(_state.value) }
        }
    }

    suspend fun replaceFromJson(content: String): DeviceKnowledgeState = mutex.withLock {
        remote?.let { client ->
            return@withLock applyRemoteState(client.command("knowledge", Bundle().apply {
                putString("operation", "replace")
                putString("content", content)
            }))
        }
        withContext(Dispatchers.IO) {
            val decoded = json.decodeFromString<DeviceKnowledgeState>(content)
            persist(decoded)
            decoded
        }
    }

    private suspend fun mutate(
        remoteOperation: String,
        arguments: Bundle,
        transform: (DeviceKnowledgeState) -> DeviceKnowledgeState
    ) = mutex.withLock {
        remote?.let { client ->
            applyRemoteState(client.command(
                "knowledge",
                Bundle(arguments).apply { putString("operation", remoteOperation) }
            ))
            return@withLock
        }
        withContext(Dispatchers.IO) {
            persist(transform(_state.value))
        }
    }

    private fun applyRemoteState(response: Bundle): DeviceKnowledgeState {
        val state = json.decodeFromString<DeviceKnowledgeState>(
            requireNotNull(response.getString("state"))
        )
        _state.value = state
        return state
    }

    private fun loadStateFromDisk(): DeviceKnowledgeState {
        if (!knowledgeFile.isFile) return DeviceKnowledgeState()
        return runCatching {
            json.decodeFromString<DeviceKnowledgeState>(knowledgeFile.readText())
        }.getOrElse { DeviceKnowledgeState() }
    }

    private fun persist(next: DeviceKnowledgeState) {
        directory.mkdirs()
        val temporary = File(directory, "${knowledgeFile.name}.tmp")
        temporary.writeText(json.encodeToString(next))
        if (!temporary.renameTo(knowledgeFile)) {
            knowledgeFile.writeText(temporary.readText())
            temporary.delete()
        }
        _state.value = next
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
