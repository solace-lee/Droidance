// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.templates

import android.content.Context
import com.droidance.core.agent.templates.TaskTemplate
import com.droidance.core.agent.templates.TaskTemplateReducer
import com.droidance.core.agent.templates.TaskTemplateState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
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

@Singleton
class LocalTaskTemplateRepository @Inject constructor(
    @ApplicationContext context: Context
) {
    private val directory = File(context.filesDir, "templates")
    private val file = File(directory, "task_templates.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<TaskTemplateState> = _state.asStateFlow()

    suspend fun upsert(template: TaskTemplate): TaskTemplate = mutex.withLock {
        withContext(Dispatchers.IO) {
            val next = TaskTemplateReducer.upsert(_state.value, template, System.currentTimeMillis())
            persist(next)
            next.templates.first { it.id == template.id }
        }
    }

    suspend fun delete(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(TaskTemplateReducer.delete(_state.value, id))
        }
    }

    suspend fun setPinned(id: String, pinned: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(TaskTemplateReducer.setPinned(_state.value, id, pinned, System.currentTimeMillis()))
        }
    }

    suspend fun recordUse(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(TaskTemplateReducer.recordUse(_state.value, id, System.currentTimeMillis()))
        }
    }

    private fun load(): TaskTemplateState {
        if (!file.isFile) return TaskTemplateState()
        return runCatching { json.decodeFromString<TaskTemplateState>(file.readText()) }
            .getOrElse { TaskTemplateState() }
    }

    private fun persist(next: TaskTemplateState) {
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
        _state.value = next
    }
}
