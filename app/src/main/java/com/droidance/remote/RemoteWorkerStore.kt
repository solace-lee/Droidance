// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.remote

import com.droidance.memory.MarkdownFileManager
import com.droidance.runtime.RuntimeProcessClient
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * User-owned remote worker registry. The resident runtime owner writes the file; the
 * presentation process only mirrors the latest list through [RuntimeProcessClient].
 */
@Singleton
class RemoteWorkerStore @Inject constructor(
    private val fileManager: MarkdownFileManager,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>? = null
) {
    @Serializable
    private data class Document(
        val schemaVersion: Int = 1,
        val workers: List<RemoteWorkerConfig> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()
    private var document = loadDocument()
    private val _workers = MutableStateFlow(document.workers)

    val workers: StateFlow<List<RemoteWorkerConfig>> get() =
        runtimeClient?.get()?.takeUnless { it.isOwner }?.remoteWorkers ?: _workers.asStateFlow()

    fun ownerWorkers(): List<RemoteWorkerConfig> = synchronized(lock) { document.workers }

    fun find(workerRef: String): RemoteWorkerConfig? = synchronized(lock) {
        val ref = workerRef.trim()
        if (ref.isEmpty()) return@synchronized null
        document.workers.firstOrNull { it.id == ref }
            ?: document.workers.firstOrNull { it.name.equals(ref, ignoreCase = true) }
    }

    fun upsert(worker: RemoteWorkerConfig): RemoteWorkerConfig = synchronized(lock) {
        val now = System.currentTimeMillis()
        val name = worker.name.trim()
        require(name.isNotEmpty() && name.length <= 80) { "Remote worker name is required" }
        val endpoint = normalizeEndpoint(worker.endpoint)
        require(endpoint.startsWith("https://") || endpoint.startsWith("http://")) {
            "Remote worker endpoint must start with http:// or https://"
        }
        val id = worker.id.trim().ifBlank { "remote-${UUID.randomUUID().toString().replace("-", "").take(10)}" }
        val existing = document.workers.firstOrNull { it.id == id }
        val saved = worker.copy(
            id = id,
            name = name,
            endpoint = endpoint,
            token = worker.token.trim(),
            createdAtMs = existing?.createdAtMs ?: worker.createdAtMs.takeIf { it > 0L } ?: now,
            updatedAtMs = now
        )
        document = document.copy(
            workers = (document.workers.filterNot { it.id == id } + saved).sortedBy(RemoteWorkerConfig::createdAtMs)
        )
        persistLocked()
        saved
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val next = document.workers.filterNot { it.id == id }
        if (next.size == document.workers.size) return@synchronized false
        document = document.copy(workers = next)
        persistLocked()
        true
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean = synchronized(lock) {
        val current = document.workers.firstOrNull { it.id == id } ?: return@synchronized false
        document = document.copy(
            workers = document.workers.map {
                if (it.id == id) current.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis()) else it
            }
        )
        persistLocked()
        true
    }

    fun clearAll(): Int = synchronized(lock) {
        val count = document.workers.size
        if (count == 0) return@synchronized 0
        document = document.copy(workers = emptyList())
        persistLocked()
        count
    }

    private fun normalizeEndpoint(raw: String): String = raw.trim().trimEnd('/')

    private fun loadDocument(): Document = runCatching {
        fileManager.readFile(FILE_PATH)?.let { json.decodeFromString<Document>(it) }
    }.getOrNull() ?: Document()

    private fun persistLocked() {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
        _workers.value = document.workers
    }

    private companion object {
        const val FILE_PATH = "remote/workers.json"
    }
}
