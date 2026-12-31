// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.remote

import android.os.Bundle
import com.droidance.runtime.RuntimeProcessClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class RemoteWorkerManager @Inject constructor(
    private val store: RemoteWorkerStore,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>
) {
    val workers: StateFlow<List<RemoteWorkerConfig>> get() = store.workers

    private val remote get() = runtimeClient.get().takeUnless { it.isOwner }

    fun upsert(worker: RemoteWorkerConfig): RemoteWorkerConfig {
        remote?.let { client ->
            val response = client.command("remoteWorkerAdmin", Bundle().apply {
                putString("operation", "upsert")
                putString("worker", Json.encodeToString(worker))
            })
            return Json.decodeFromString(requireNotNull(response.getString("worker")))
        }
        return store.upsert(worker)
    }

    fun delete(id: String): Boolean = remote?.let { client ->
        client.command("remoteWorkerAdmin", Bundle().apply {
            putString("operation", "delete")
            putString("id", id)
        }).getBoolean("result")
    } ?: store.delete(id)

    fun setEnabled(id: String, enabled: Boolean): Boolean = remote?.let { client ->
        client.command("remoteWorkerAdmin", Bundle().apply {
            putString("operation", "enable")
            putString("id", id)
            putBoolean("enabled", enabled)
        }).getBoolean("result")
    } ?: store.setEnabled(id, enabled)

    fun resolve(workerRef: String?): RemoteWorkerConfig? {
        val ref = workerRef?.trim().orEmpty()
        if (ref.isNotEmpty()) return workers.value.firstOrNull { it.id == ref }
            ?: workers.value.firstOrNull { it.name.equals(ref, ignoreCase = true) }
        return workers.value.singleOrNull { it.enabled }
    }
}
