// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.memory

import com.droidance.core.knowledge.memory.PersonalMemoryDocument
import com.droidance.core.knowledge.memory.PersonalMemoryItem
import com.droidance.core.knowledge.memory.PersonalMemoryPolicy
import com.droidance.core.knowledge.memory.PersonalMemoryReducer
import com.droidance.core.knowledge.memory.PersonalMemoryScope
import com.droidance.core.knowledge.memory.PersonalMemorySelector
import com.droidance.core.knowledge.memory.PersonalMemorySelection
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class PersonalMemoryStore @Inject constructor(
    private val fileManager: MarkdownFileManager
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()

    fun snapshot(nowMs: Long = System.currentTimeMillis()): PersonalMemoryDocument =
        synchronized(lock) { load().let { PersonalMemoryReducer.pruneExpired(it, nowMs) } }

    fun items(nowMs: Long = System.currentTimeMillis()): List<PersonalMemoryItem> = snapshot(nowMs).items

    fun upsert(
        content: String,
        scope: PersonalMemoryScope = PersonalMemoryScope.GLOBAL,
        target: String = "",
        source: String = "manual",
        expiresAtMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): PersonalMemoryItem = synchronized(lock) {
        val document = load()
        val draft = PersonalMemoryItem(
            id = UUID.randomUUID().toString(),
            content = content,
            scope = scope,
            target = target,
            source = source,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            expiresAtMs = expiresAtMs
        )
        val next = PersonalMemoryReducer.upsert(document, draft, nowMs)
        val clean = PersonalMemoryPolicy.sanitizeContent(content)
        val cleanTarget = if (scope == PersonalMemoryScope.GLOBAL) "" else PersonalMemoryPolicy.sanitizeTarget(target)
        val saved = next.items.firstOrNull {
            it.scope == scope &&
                it.target.equals(cleanTarget, ignoreCase = true) &&
                it.content.equals(clean, ignoreCase = true)
        } ?: next.items.first()
        persist(next)
        saved
    }

    fun update(
        id: String,
        content: String,
        scope: PersonalMemoryScope,
        target: String,
        source: String = "manual",
        expiresAtMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): PersonalMemoryItem? = synchronized(lock) {
        val document = load()
        val existing = document.items.firstOrNull { it.id == id } ?: return@synchronized null
        val clean = PersonalMemoryPolicy.validateForStorage(content, scope, target)
        val updated = existing.copy(
            content = clean,
            scope = scope,
            target = if (scope == PersonalMemoryScope.GLOBAL) "" else PersonalMemoryPolicy.sanitizeTarget(target),
            source = source,
            updatedAtMs = maxOf(nowMs, existing.createdAtMs),
            expiresAtMs = expiresAtMs
        )
        val next = PersonalMemoryReducer.upsert(document, updated, nowMs)
        persist(next)
        next.items.firstOrNull {
            it.scope == updated.scope &&
                it.target.equals(updated.target, ignoreCase = true) &&
                it.content.equals(updated.content, ignoreCase = true)
        } ?: updated
    }

    fun delete(id: String, nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val result = PersonalMemoryReducer.delete(load(), id)
        if (result.removed > 0) persist(result.document)
        result.removed > 0
    }

    fun forget(query: String, nowMs: Long = System.currentTimeMillis()): Int = synchronized(lock) {
        val result = PersonalMemoryReducer.forget(load(), query)
        if (result.removed > 0) persist(result.document)
        result.removed
    }

    fun select(
        query: String,
        nowMs: Long = System.currentTimeMillis(),
        foregroundPackage: String? = null,
        contactName: String? = null,
        limit: Int = 6
    ): List<PersonalMemorySelection> =
        PersonalMemorySelector.select(snapshot(nowMs), query, nowMs, foregroundPackage, contactName, limit)

    private fun load(): PersonalMemoryDocument {
        val raw = fileManager.readFile(FILE_PATH).orEmpty()
        if (raw.isBlank()) return PersonalMemoryDocument()
        return runCatching { json.decodeFromString<PersonalMemoryDocument>(raw) }
            .getOrElse { PersonalMemoryDocument() }
    }

    private fun persist(document: PersonalMemoryDocument) {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
    }

    private companion object {
        const val FILE_PATH = "memory/personal_memory.json"
    }
}
