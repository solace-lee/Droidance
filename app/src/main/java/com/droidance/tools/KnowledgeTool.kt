// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.agent.event.ToolExecutionStatus
import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.knowledge.device.ContactKnowledgeRow
import com.droidance.core.knowledge.device.DeviceKnowledgeContacts
import com.droidance.core.knowledge.device.DeviceKnowledgeKind
import com.droidance.core.knowledge.device.DeviceKnowledgeRecord
import com.droidance.core.knowledge.device.DeviceKnowledgeStatus
import com.droidance.core.knowledge.memory.PersonalMemoryItem
import com.droidance.core.knowledge.memory.PersonalMemoryRejectedException
import com.droidance.core.knowledge.memory.PersonalMemoryScope
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import com.droidance.knowledge.LocalDeviceKnowledgeRepository
import com.droidance.knowledge.AppAdapterRepository
import com.droidance.memory.PersonalMemoryStore
import com.droidance.voicecontacts.LocalVoiceContactRepository
import com.droidance.voicecontacts.VoiceContactImportMode
import com.droidance.voicecontacts.VoiceContactLimits
import com.droidance.voicecontacts.VoiceContactSummary
import com.droidance.voicecontacts.VoiceContactText
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Agent-facing control surface for the same local knowledge store shown in Workbench. */
class KnowledgeTool(
    private val repository: LocalDeviceKnowledgeRepository,
    private val voiceContacts: LocalVoiceContactRepository,
    private val personalMemory: PersonalMemoryStore,
    private val appAdapters: AppAdapterRepository,
    private val description: String,
    private val queryContent: suspend (String) -> ToolExecutionResult,
    private val scope: () -> TurnEventScope,
    private val callId: suspend () -> String?
) : Tool {
    override val name = "knowledge"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.SYSTEM

    override val definition: ToolDefinition
        get() = ToolDefinition(
            name = name,
            description = description,
            parameters = linkedMapOf(
                "op" to ToolParameter(
                    "string",
                    "Knowledge store operation.",
                    true,
                    enumValues = listOf(
                        "search", "list", "upsert", "verify", "archive", "import_contacts",
                        "import_voice_contacts", "resolve_voice_contact",
                        "record_voice_correction", "voice_contacts_status",
                        "memory_upsert", "memory_list", "memory_search", "memory_delete", "memory_forget",
                        "app_adapter"
                    )
                ),
                "query" to ToolParameter("string", "Search query for op=search.", false),
                "content" to ToolParameter(
                    "string",
                    "Memory content for op=memory_upsert. Never store credentials, tokens, passwords or verification codes.",
                    false
                ),
                "memory_scope" to ToolParameter(
                    "string",
                    "Personal memory scope for memory operations.",
                    false,
                    enumValues = listOf("global", "contact", "app")
                ),
                "memory_target" to ToolParameter(
                    "string",
                    "Contact name/number or Android package name for scoped personal memory.",
                    false
                ),
                "expires_in_days" to ToolParameter(
                    "integer",
                    "Optional expiry in days for memory_upsert (1-3650).",
                    false
                ),
                "path" to ToolParameter(
                    "string",
                    "Absolute local path to a JSON voice-contact dictionary for op=import_voice_contacts.",
                    false
                ),
                "mode" to ToolParameter(
                    "string",
                    "Voice-contact import mode. Defaults to merge.",
                    false,
                    enumValues = listOf("merge", "replace")
                ),
                "contact_id" to ToolParameter(
                    "string",
                    "Voice-contact id returned by resolve_voice_contact.",
                    false
                ),
                "alias" to ToolParameter(
                    "string",
                    "User-confirmed spoken alias to associate with contact_id.",
                    false
                ),
                "id" to ToolParameter("string", "Existing knowledge id for update, verify or archive.", false),
                "kind" to ToolParameter(
                    "string",
                    "Knowledge category. Omit on update to preserve the current kind.",
                    false,
                    enumValues = DeviceKnowledgeKind.entries.map { it.name.lowercase() }
                ),
                "title" to ToolParameter("string", "Stable short title.", false),
                "summary" to ToolParameter("string", "Concise fact or description.", false),
                "package_name" to ToolParameter("string", "Optional Android package name.", false),
                "facts" to ToolParameter(
                    "array",
                    "Atomic facts; omit on update to preserve existing facts.",
                    false,
                    items = ToolParameter("string", "One fact.")
                ),
                "steps" to ToolParameter(
                    "array",
                    "Ordered reusable steps.",
                    false,
                    items = ToolParameter("string", "One step.")
                ),
                "tags" to ToolParameter(
                    "array",
                    "Search aliases and tags.",
                    false,
                    items = ToolParameter("string", "One tag.")
                ),
                "confidence" to ToolParameter(
                    "number",
                    "Confidence between 0 and 1.",
                    false
                ),
                "verified" to ToolParameter(
                    "boolean",
                    "Mark the entry verified from current direct evidence.",
                    false
                ),
                "limit" to ToolParameter("integer", "Maximum records returned by search or list.", false),
                "include_archived" to ToolParameter("boolean", "Include archived entries in list.", false),
                "note" to ToolParameter("string", "Optional review note for archive.", false),
                "evidence_refs" to ToolParameter(
                    "array",
                    "Original evidence references for verify.",
                    false,
                    items = ToolParameter("string", "Evidence reference.")
                )
            )
        )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return ToolProtocolResult.invalidArguments()
        val operation = input.text("op")?.lowercase()
            ?: return ToolProtocolResult.missingArgument("op")
        return try {
            when (operation) {
                "search" -> search(input)
                "list" -> list(input)
                "upsert" -> upsert(input)
                "verify" -> verify(input)
                "archive" -> archive(input)
                "import_contacts" -> importContacts()
                "import_voice_contacts" -> importVoiceContacts(input)
                "resolve_voice_contact" -> resolveVoiceContact(input)
                "record_voice_correction" -> recordVoiceCorrection(input)
                "voice_contacts_status" -> voiceContactsStatus()
                "memory_upsert" -> upsertPersonalMemory(input)
                "memory_list" -> listPersonalMemory(input)
                "memory_search" -> searchPersonalMemory(input)
                "memory_delete" -> deletePersonalMemory(input)
                "memory_forget" -> forgetPersonalMemory(input)
                "app_adapter" -> appAdapter(input)
                else -> ToolProtocolResult.invalidArgument("op", "unsupported_operation", operation)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalArgumentException) {
            ToolProtocolResult.invalidArgument("knowledge", error.message.orEmpty().take(160))
        } catch (error: Exception) {
            ToolProtocolResult.failed("KNOWLEDGE_OPERATION_FAILED", retryable = true, error = error)
        }
    }

    private suspend fun search(input: JsonObject): ToolExecutionResult {
        val query = input.text("query") ?: return ToolProtocolResult.missingArgument("query")
        val limit = (input.int("limit") ?: 8).coerceIn(1, 20)
        val hits = repository.search(query, limit = limit)
        val payload = buildJsonObject {
            put("operation", "search")
            put("store", "workbench_knowledge")
            put("count", hits.size)
            put("items", buildJsonArray {
                hits.forEach { hit ->
                    add(recordJson(hit.record, details = true))
                }
            })
        }
        return success(payload)
    }

    private suspend fun list(input: JsonObject): ToolExecutionResult {
        val kind = input.text("kind")?.let(::parseKind)
            ?: if (input.containsKey("kind")) {
                return ToolProtocolResult.invalidArgument("kind", "unsupported_value")
            } else null
        val limit = (input.int("limit") ?: 50).coerceIn(1, 100)
        val includeArchived = input.boolean("include_archived") ?: false
        val records = repository.state.value.records.asSequence()
            .filter { kind == null || it.kind == kind }
            .filter { includeArchived || it.status != DeviceKnowledgeStatus.ARCHIVED }
            .take(limit)
            .map { recordJson(it, details = false) }
            .toList()
        val payload = buildJsonObject {
            put("operation", "list")
            put("store", "workbench_knowledge")
            put("count", records.size)
            put("items", JsonArray(records))
        }
        return success(payload)
    }

    private suspend fun upsert(input: JsonObject): ToolExecutionResult {
        val id = input.text("id")
        val existing = id?.let { wanted -> repository.state.value.records.firstOrNull { it.id == wanted } }
        val title = input.text("title") ?: existing?.title
            ?: return ToolProtocolResult.missingArgument("title")
        val summary = input.text("summary") ?: existing?.summary
            ?: return ToolProtocolResult.missingArgument("summary")
        if (title.length > 200) return ToolProtocolResult.invalidArgument("title", "too_long")
        if (summary.length > 4_000) return ToolProtocolResult.invalidArgument("summary", "too_long")
        val kind = when {
            input.containsKey("kind") -> input.text("kind")?.let(::parseKind)
                ?: return ToolProtocolResult.invalidArgument("kind", "unsupported_value")
            existing != null -> existing.kind
            else -> DeviceKnowledgeKind.WORKFLOW
        }
        val facts = if (input.containsKey("facts")) {
            parseStringList(input["facts"], maxItems = 40, maxChars = 1_000)
                ?: return ToolProtocolResult.invalidArgument("facts", "must_be_string_array")
        } else existing?.facts.orEmpty()
        val steps = if (input.containsKey("steps")) {
            parseStringList(input["steps"], maxItems = 30, maxChars = 1_000)
                ?: return ToolProtocolResult.invalidArgument("steps", "must_be_string_array")
        } else existing?.steps.orEmpty()
        val tags = if (input.containsKey("tags")) {
            parseStringList(input["tags"], maxItems = 40, maxChars = 100)
                ?: return ToolProtocolResult.invalidArgument("tags", "must_be_string_array")
        } else existing?.tags.orEmpty()
        val packageName = if (input.containsKey("package_name")) {
            input.text("package_name")
        } else existing?.packageName
        val confidence = if (input.containsKey("confidence")) {
            input.double("confidence")
                ?: return ToolProtocolResult.invalidArgument("confidence", "must_be_number")
        } else existing?.confidence ?: 0.5
        if (!confidence.isFinite() || confidence !in 0.0..1.0) {
            return ToolProtocolResult.invalidArgument("confidence", "outside_range")
        }
        val verifiedNow = if (input.containsKey("verified")) {
            input.boolean("verified")
                ?: return ToolProtocolResult.invalidArgument("verified", "must_be_boolean")
        } else false
        val now = System.currentTimeMillis()
        val currentScope = scope()
        val reference = callId()?.let { "tool:knowledge:${currentScope.turnId}:$it" }
        val record = DeviceKnowledgeRecord(
            id = existing?.id ?: id ?: "agent-${UUID.randomUUID().toString().replace("-", "").take(12)}",
            kind = kind,
            title = title,
            summary = summary,
            packageName = packageName,
            screenKey = existing?.screenKey,
            facts = facts,
            steps = steps,
            preconditions = existing?.preconditions.orEmpty(),
            pitfalls = existing?.pitfalls.orEmpty(),
            tags = tags,
            deviceFingerprint = existing?.deviceFingerprint,
            minApiLevel = existing?.minApiLevel,
            maxApiLevel = existing?.maxApiLevel,
            confidence = if (verifiedNow) maxOf(confidence, 0.9) else confidence,
            status = when {
                verifiedNow || existing?.status == DeviceKnowledgeStatus.VERIFIED ->
                    DeviceKnowledgeStatus.VERIFIED
                existing?.status == DeviceKnowledgeStatus.STALE -> DeviceKnowledgeStatus.STALE
                else -> DeviceKnowledgeStatus.CANDIDATE
            },
            successCount = existing?.successCount ?: 0,
            failureCount = existing?.failureCount ?: 0,
            sourceRefs = (existing?.sourceRefs.orEmpty() + listOfNotNull(reference)).distinct(),
            sourceTurnId = existing?.sourceTurnId ?: currentScope.turnId,
            sourceThreadId = existing?.sourceThreadId ?: currentScope.threadId,
            createdAtMs = existing?.createdAtMs?.takeIf { it > 0L } ?: now,
            updatedAtMs = now,
            lastUsedAtMs = existing?.lastUsedAtMs,
            lastVerifiedAtMs = if (verifiedNow) now else existing?.lastVerifiedAtMs,
            reviewNote = if (verifiedNow) null else existing?.reviewNote,
            reviewedAtMs = if (verifiedNow) now else existing?.reviewedAtMs
        )
        val saved = repository.upsert(record)
        val payload = buildJsonObject {
            put("operation", "upsert")
            put("store", "workbench_knowledge")
            put("persistence_confirmed", true)
            put("record", recordJson(saved, details = true))
        }
        return success(payload, changed = true)
    }

    private suspend fun verify(input: JsonObject): ToolExecutionResult {
        val id = input.text("id") ?: return ToolProtocolResult.missingArgument("id")
        val refs = if (input.containsKey("evidence_refs")) {
            parseStringList(input["evidence_refs"], maxItems = 20, maxChars = 300)
                ?: return ToolProtocolResult.invalidArgument("evidence_refs", "must_be_string_array")
        } else listOfNotNull(callId()?.let { "tool:knowledge:verify:$it" })
        repository.verify(id, refs)
        val saved = repository.state.value.records.firstOrNull { it.id == id }
            ?: return ToolProtocolResult.notExecuted("KNOWLEDGE_NOT_FOUND", retryable = false)
        return success(buildJsonObject {
            put("operation", "verify")
            put("store", "workbench_knowledge")
            put("persistence_confirmed", true)
            put("record", recordJson(saved, details = false))
        }, changed = true)
    }

    private suspend fun archive(input: JsonObject): ToolExecutionResult {
        val id = input.text("id") ?: return ToolProtocolResult.missingArgument("id")
        repository.archive(id, input.text("note"))
        val saved = repository.state.value.records.firstOrNull { it.id == id }
            ?: return ToolProtocolResult.notExecuted("KNOWLEDGE_NOT_FOUND", retryable = false)
        return success(buildJsonObject {
            put("operation", "archive")
            put("store", "workbench_knowledge")
            put("persistence_confirmed", true)
            put("record", recordJson(saved, details = false))
        }, changed = true)
    }

    private suspend fun importContacts(): ToolExecutionResult {
        val rows = mutableListOf<ContactKnowledgeRow>()
        var offset = 0
        var hasMore = true
        var pages = 0
        while (hasMore && pages < MAX_CONTACT_PAGES) {
            val result = queryContent(buildJsonObject {
                put("uri", CONTACTS_PHONE_URI)
                put("projection", JsonArray(listOf(
                    "contact_id", "display_name", "number", "type", "label"
                ).map(::JsonPrimitive)))
                put("sort_order", "display_name COLLATE LOCALIZED ASC")
                put("limit", CONTACT_PAGE_SIZE)
                put("offset", offset)
            }.toString())
            if (result.executionStatus != ToolExecutionStatus.SUCCEEDED) return result
            val data = result.data as? JsonObject
                ?: return ToolProtocolResult.failed("CONTACTS_QUERY_FAILED", retryable = true)
            val page = data["rows"] as? JsonArray
                ?: return ToolProtocolResult.failed("CONTACTS_QUERY_FAILED", retryable = true)
            page.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val contactId = (row["contact_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val displayName = (row["display_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val number = (row["number"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val label = (row["label"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                    ?: phoneTypeLabel((row["type"] as? JsonPrimitive)?.intOrNull)
                if (displayName.isNotBlank() && number.isNotBlank()) {
                    rows += ContactKnowledgeRow(contactId, displayName, number, label)
                }
            }
            offset += page.size
            hasMore = (data["has_more"] as? JsonPrimitive)?.booleanOrNull == true && page.isNotEmpty()
            pages++
        }
        val records = DeviceKnowledgeContacts.build(
            rows = rows,
            deviceFingerprint = repository.currentContext().deviceFingerprint,
            existing = repository.state.value.records.associateBy(DeviceKnowledgeRecord::id),
            nowMs = System.currentTimeMillis()
        )
        val imported = repository.importContacts(records)
        val payload = buildJsonObject {
            put("operation", "import_contacts")
            put("store", "workbench_knowledge")
            put("kind", "contact")
            put("persistence_confirmed", true)
            put("imported_contacts", imported.records.size)
            put("phone_rows", rows.size)
            put("archived_stale_contacts", imported.archivedCount)
            put("truncated", hasMore)
        }
        return success(payload, changed = imported.records.isNotEmpty() || imported.archivedCount > 0)
    }

    private suspend fun importVoiceContacts(input: JsonObject): ToolExecutionResult {
        val path = input.text("path") ?: return ToolProtocolResult.missingArgument("path")
        if (path.length > 1_024) return ToolProtocolResult.invalidArgument("path", "too_long")
        val file = File(path)
        if (!file.isAbsolute) return ToolProtocolResult.invalidArgument("path", "must_be_absolute")
        if (!file.isFile) {
            return ToolProtocolResult.failed("VOICE_CONTACTS_FILE_NOT_FOUND", retryable = true)
        }
        if (file.length() > VoiceContactLimits.MAX_IMPORT_BYTES) {
            return ToolProtocolResult.invalidArgument("path", "file_too_large")
        }
        val mode = when (val raw = input.text("mode")?.lowercase()) {
            null, "merge" -> VoiceContactImportMode.MERGE
            "replace" -> VoiceContactImportMode.REPLACE
            else -> return ToolProtocolResult.invalidArgument("mode", "unsupported_value", raw)
        }
        val content = withContext(Dispatchers.IO) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        } ?: return ToolProtocolResult.failed("VOICE_CONTACTS_FILE_READ_FAILED", retryable = true)
        if (content.toByteArray(Charsets.UTF_8).size > VoiceContactLimits.MAX_IMPORT_BYTES) {
            return ToolProtocolResult.invalidArgument("path", "file_too_large")
        }
        val state = voiceContacts.importContent(content, mode)
        val payload = buildJsonObject {
            put("operation", "import_voice_contacts")
            put("store", "voice_contact_lexicon")
            put("persistence_confirmed", true)
            put("mode", mode.name.lowercase())
            put("stats", voiceContactSummaryJson(state.summary))
        }
        return success(payload, changed = state.contacts.isNotEmpty())
    }

    private suspend fun resolveVoiceContact(input: JsonObject): ToolExecutionResult {
        val query = input.text("query") ?: return ToolProtocolResult.missingArgument("query")
        if (query.length > 500) return ToolProtocolResult.invalidArgument("query", "too_long")
        val limit = (input.int("limit") ?: 5).coerceIn(1, 5)
        val resolution = voiceContacts.resolve(query, limit)
        val payload = buildJsonObject {
            put("operation", "resolve_voice_contact")
            put("store", "voice_contact_lexicon")
            put("status", resolution.status.name.lowercase())
            put("requires_confirmation", resolution.requiresConfirmation)
            put("candidate_count", resolution.candidates.size)
            put("candidates", buildJsonArray {
                resolution.candidates.forEach { candidate ->
                    add(buildJsonObject {
                        put("contact_id", candidate.contactId)
                        put("display_name", candidate.displayName)
                        put("matched_alias", candidate.matchedAlias)
                        put("matched_source", candidate.matchedSource)
                        put("match_type", candidate.matchType.name.lowercase())
                        put("confidence", candidate.confidence)
                        put("explicit_target", candidate.explicitTarget)
                        put("correction", candidate.correction)
                    })
                }
            })
        }
        return success(payload)
    }

    private suspend fun recordVoiceCorrection(input: JsonObject): ToolExecutionResult {
        val contactId = input.text("contact_id")
            ?: return ToolProtocolResult.missingArgument("contact_id")
        val alias = input.text("alias") ?: return ToolProtocolResult.missingArgument("alias")
        if (alias.length > 120) return ToolProtocolResult.invalidArgument("alias", "too_long")
        if (VoiceContactText.normalizeText(alias).isBlank()) {
            return ToolProtocolResult.invalidArgument("alias", "must_contain_letters_or_digits")
        }
        val saved = voiceContacts.recordCorrection(contactId, alias)
            ?: return ToolProtocolResult.notExecuted("VOICE_CONTACT_NOT_FOUND", retryable = false)
        val summary = voiceContacts.state.value.summary
        val payload = buildJsonObject {
            put("operation", "record_voice_correction")
            put("store", "voice_contact_lexicon")
            put("persistence_confirmed", true)
            put("correction", buildJsonObject {
                put("contact_id", saved.contactId)
                put("alias", saved.alias)
                put("compact_pinyin", saved.compactPinyin)
                put("initials", saved.initials)
                put("use_count", saved.useCount)
            })
            put("stats", voiceContactSummaryJson(summary))
        }
        return success(payload, changed = true)
    }

    private fun voiceContactsStatus(): ToolExecutionResult {
        val summary = voiceContacts.state.value.summary
        val payload = buildJsonObject {
            put("operation", "voice_contacts_status")
            put("store", "voice_contact_lexicon")
            put("imported", !summary.isEmpty)
            put("stats", voiceContactSummaryJson(summary))
        }
        return success(payload)
    }

    private fun upsertPersonalMemory(input: JsonObject): ToolExecutionResult {
        val content = input.text("content") ?: input.text("summary")
            ?: return ToolProtocolResult.missingArgument("content")
        val scope = when (val raw = input.text("memory_scope")?.lowercase()) {
            null, "global" -> PersonalMemoryScope.GLOBAL
            "contact" -> PersonalMemoryScope.CONTACT
            "app" -> PersonalMemoryScope.APP
            else -> return ToolProtocolResult.invalidArgument("memory_scope", "unsupported_value", raw)
        }
        val target = input.text("memory_target").orEmpty()
        val expiresInDays = input.int("expires_in_days")
        if (expiresInDays != null && expiresInDays !in 1..3_650) {
            return ToolProtocolResult.invalidArgument("expires_in_days", "outside_range")
        }
        val now = System.currentTimeMillis()
        val item = try {
            personalMemory.upsert(
                content = content,
                scope = scope,
                target = target,
                source = "agent",
                expiresAtMs = expiresInDays?.let { now + it * 86_400_000L },
                nowMs = now
            )
        } catch (error: PersonalMemoryRejectedException) {
            return ToolProtocolResult.notExecuted(error.reason, retryable = false)
        } catch (error: IllegalArgumentException) {
            return ToolProtocolResult.invalidArgument("memory", error.message.orEmpty())
        }
        return success(buildJsonObject {
            put("operation", "memory_upsert")
            put("store", "personal_memory")
            put("persistence_confirmed", true)
            put("item", personalMemoryJson(item))
        }, changed = true)
    }

    private fun listPersonalMemory(input: JsonObject): ToolExecutionResult {
        val limit = (input.int("limit") ?: 50).coerceIn(1, 200)
        val scope = input.text("memory_scope")?.lowercase()?.let { raw ->
            when (raw) {
                "global" -> PersonalMemoryScope.GLOBAL
                "contact" -> PersonalMemoryScope.CONTACT
                "app" -> PersonalMemoryScope.APP
                else -> return ToolProtocolResult.invalidArgument("memory_scope", "unsupported_value", raw)
            }
        }
        val items = personalMemory.items().filter { scope == null || it.scope == scope }.take(limit)
        return success(buildJsonObject {
            put("operation", "memory_list")
            put("store", "personal_memory")
            put("count", items.size)
            put("items", JsonArray(items.map(::personalMemoryJson)))
        })
    }

    private fun searchPersonalMemory(input: JsonObject): ToolExecutionResult {
        val query = input.text("query") ?: return ToolProtocolResult.missingArgument("query")
        val limit = (input.int("limit") ?: 8).coerceIn(1, 20)
        val hits = personalMemory.select(query, limit = limit)
        return success(buildJsonObject {
            put("operation", "memory_search")
            put("store", "personal_memory")
            put("count", hits.size)
            put("items", JsonArray(hits.map { hit ->
                buildJsonObject {
                    put("score", hit.score)
                    put("item", personalMemoryJson(hit.item))
                }
            }))
        })
    }

    private fun deletePersonalMemory(input: JsonObject): ToolExecutionResult {
        val id = input.text("id") ?: input.text("memory_id")
            ?: return ToolProtocolResult.missingArgument("id")
        val deleted = personalMemory.delete(id)
        return success(buildJsonObject {
            put("operation", "memory_delete")
            put("store", "personal_memory")
            put("id", id)
            put("deleted", deleted)
        }, changed = deleted)
    }

    private fun forgetPersonalMemory(input: JsonObject): ToolExecutionResult {
        val query = input.text("query") ?: return ToolProtocolResult.missingArgument("query")
        val removed = personalMemory.forget(query)
        return success(buildJsonObject {
            put("operation", "memory_forget")
            put("store", "personal_memory")
            put("query", query)
            put("removed", removed)
        }, changed = removed > 0)
    }

    private fun appAdapter(input: JsonObject): ToolExecutionResult {
        val packageName = input.text("package_name")
        val query = input.text("query").orEmpty()
        val matches = appAdapters.resolve(packageName, query).take(3)
        val payload = buildJsonObject {
            put("operation", "app_adapter")
            put("store", "builtin_app_adapters")
            put("count", matches.size)
            put("matches", buildJsonArray {
                matches.forEach { match ->
                    add(buildJsonObject {
                        put("id", match.adapter.id)
                        put("app_name", match.adapter.appName)
                        put("package_name", match.packageName)
                        put("freshness", match.freshness.name.lowercase())
                        match.installedVersion?.let { put("installed_version", it) }
                        put("matched_page", match.matchedPage?.id)
                        put("context", com.droidance.core.knowledge.device.AppAdapterRegistry.render(match))
                    })
                }
            })
        }
        return success(payload)
    }

    private fun personalMemoryJson(item: PersonalMemoryItem): JsonObject = buildJsonObject {
        put("id", item.id)
        put("content", item.content)
        put("scope", item.scope.name.lowercase())
        put("target", item.target)
        put("source", item.source)
        put("created_at_ms", item.createdAtMs)
        put("updated_at_ms", item.updatedAtMs)
        item.expiresAtMs?.let { put("expires_at_ms", it) }
    }

    private fun voiceContactSummaryJson(summary: VoiceContactSummary): JsonObject = buildJsonObject {
        put("contact_count", summary.contactCount)
        put("alias_count", summary.aliasCount)
        put("pronunciation_count", summary.pronunciationCount)
        put("ambiguous_group_count", summary.ambiguousGroupCount)
        put("ambiguous_contact_count", summary.ambiguousContactCount)
        put("needs_review_count", summary.needsReviewCount)
        put("correction_count", summary.correctionCount)
        if (summary.source.isNotBlank()) put("source", summary.source)
        summary.importedAtMs?.let { put("imported_at_ms", it) }
    }

    private fun recordJson(record: DeviceKnowledgeRecord, details: Boolean): JsonObject = buildJsonObject {
        put("id", record.id)
        put("kind", record.kind.name.lowercase())
        put("title", record.title)
        put("summary", record.summary)
        put("status", record.status.name.lowercase())
        put("confidence", record.confidence)
        record.packageName?.let { put("package_name", it) }
        if (details) {
            put("facts", JsonArray(record.facts.map(::JsonPrimitive)))
            put("steps", JsonArray(record.steps.map(::JsonPrimitive)))
            put("tags", JsonArray(record.tags.map(::JsonPrimitive)))
        }
    }

    private fun success(payload: JsonObject, changed: Boolean = false): ToolExecutionResult =
        ToolProtocolResult.success(payload.toString()).copy(
            data = payload,
            stateChanged = changed
        )

    private fun parseKind(raw: String): DeviceKnowledgeKind? =
        DeviceKnowledgeKind.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }

    private fun parseStringList(element: kotlinx.serialization.json.JsonElement?, maxItems: Int, maxChars: Int): List<String>? {
        val array = element as? JsonArray ?: return null
        val values = array.map { item ->
            val primitive = item as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            primitive.content.trim().take(maxChars)
        }.filter(String::isNotBlank).distinct().take(maxItems)
        return values
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf(String::isNotBlank)

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun phoneTypeLabel(type: Int?): String = when (type) {
        1 -> "\u4f4f\u5b85"
        2 -> "\u624b\u673a"
        3 -> "\u5de5\u4f5c"
        else -> "\u7535\u8bdd"
    }

    private companion object {
        const val CONTACTS_PHONE_URI = "content://com.android.contacts/data/phones"
        const val CONTACT_PAGE_SIZE = 100
        const val MAX_CONTACT_PAGES = 500
    }
}
