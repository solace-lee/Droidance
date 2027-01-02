// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.memory

import com.droidance.core.agent.memory.*
import com.droidance.core.knowledge.memory.*
import com.droidance.core.persistence.memory.*

import com.droidance.memory.*

import com.droidance.core.agent.event.AGENT_READ_EVENT_CONTRACT_VERSION
import com.droidance.core.agent.event.MemoryContextItemPayload
import com.droidance.core.agent.event.MemoryContextLoadedEventPayload
import com.droidance.core.agent.event.MemoryContextScope
import com.droidance.core.agent.config.MemoryContextPolicy
import java.security.MessageDigest
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

@Singleton
class ProgressiveMemoryContextProjector @Inject constructor(
    private val durableMemoryStore: DurableMemoryStore,
    private val sessionIndex: SessionIndex,
    private val experiences: ExperienceRepository,
    private val personalMemoryStore: PersonalMemoryStore
) {
    suspend fun project(query: String, policy: MemoryContextPolicy, foregroundPackage: String?): MemoryContextLoadedEventPayload =
        coroutineScope {
            val durable = async(Dispatchers.Default) { durableMemoryStore.contextSnapshot().entries }
            val episodes = async(Dispatchers.Default) { sessionIndex.episodeHints(query) }
            val methods = async(Dispatchers.Default) {
                experiences.contextHints(query, foregroundPackage, policy.experienceContextItems).map { row ->
                    MemoryContextItemPayload(row.ref, MemoryContextScope.EXPERIENCE, row.summary)
                }
            }
            val personal = async(Dispatchers.Default) {
                personalMemoryStore.select(
                    query = query,
                    foregroundPackage = foregroundPackage,
                    limit = policy.relatedMemoryMaxItems.coerceAtLeast(4)
                ).map { selection ->
                    val item = selection.item
                    ProgressiveMemoryEntry(
                        ref = "personal:${item.id}",
                        scope = ProgressiveMemoryScope.LONG_TERM,
                        category = "personal_${item.scope.name.lowercase()}",
                        content = item.content,
                        updatedAt = Instant.ofEpochMilli(item.updatedAtMs).toString(),
                        revision = item.updatedAtMs.toString(),
                        expiresAt = item.expiresAtMs?.let { Instant.ofEpochMilli(it).toString() }
                    )
                }
            }
            val (history, durableSelected) = ProgressiveMemorySelector.select(
                entries = durable.await() + personal.await() + episodes.await(),
                query = query,
                coreProfileCategories = policy.coreProfileCategories.toSet(),
                coreProfileMaxItems = policy.coreProfileMaxItems,
                relatedMemoryMaxItems = policy.relatedMemoryMaxItems,
                summaryMaxChars = policy.summaryMaxChars
            ).partition { it.scope == MemoryContextScope.EPISODE }
            MemoryContextLoadedEventPayload(
                contractVersion = AGENT_READ_EVENT_CONTRACT_VERSION,
                queryHash = sha256(listOfNotNull(query, foregroundPackage).joinToString("\n")),
                // Preserve active preferences and method boundaries if the rendered index fills up.
                items = durableSelected + methods.await() + history
            )
        }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }
}
