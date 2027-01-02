// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.knowledge.memory

import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
enum class PersonalMemoryScope {
    GLOBAL,
    CONTACT,
    APP
}

@Serializable
data class PersonalMemoryItem(
    val id: String,
    val content: String,
    val scope: PersonalMemoryScope = PersonalMemoryScope.GLOBAL,
    val target: String = "",
    val source: String = "manual",
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
    val expiresAtMs: Long? = null
) {
    init {
        require(id.isNotBlank() && id.length <= 100) { "Personal memory id is invalid" }
        require(content.isNotBlank() && content.length <= PersonalMemoryPolicy.MAX_CONTENT_CHARS) {
            "Personal memory content is invalid"
        }
        require(target.length <= PersonalMemoryPolicy.MAX_TARGET_CHARS) { "Personal memory target is too long" }
        require(scope == PersonalMemoryScope.GLOBAL || target.isNotBlank()) {
            "Scoped personal memory requires a target"
        }
        require(source.length <= 80) { "Personal memory source is too long" }
        require(createdAtMs >= 0L && updatedAtMs >= 0L) { "Personal memory timestamps are invalid" }
        require(expiresAtMs == null || expiresAtMs >= 0L) { "Personal memory expiry is invalid" }
    }

    fun isActive(nowMs: Long): Boolean = expiresAtMs == null || expiresAtMs > nowMs
}

@Serializable
data class PersonalMemoryDocument(
    val schemaVersion: Int = CURRENT_PERSONAL_MEMORY_SCHEMA_VERSION,
    val items: List<PersonalMemoryItem> = emptyList()
) {
    init {
        require(schemaVersion == CURRENT_PERSONAL_MEMORY_SCHEMA_VERSION) {
            "Unsupported personal memory schema version: $schemaVersion"
        }
        require(items.map(PersonalMemoryItem::id).distinct().size == items.size) {
            "Personal memory ids must be unique"
        }
    }
}

class PersonalMemoryRejectedException(val reason: String) : IllegalArgumentException(reason)

object PersonalMemoryPolicy {
    const val MAX_CONTENT_CHARS = 500
    const val MAX_TARGET_CHARS = 120
    const val MAX_ITEMS = 200

    private val secretPatterns = listOf(
        Regex("""(?i)\b(?:api[ _-]?key|access[ _-]?token|secret|password|passwd|pwd)\s*[:=：]\s*\S{6,}"""),
        Regex("""(?i)\b(?:sk-[a-z0-9_-]{16,}|gh[pousr]_[a-z0-9]{20,}|AKIA[0-9A-Z]{16})\b"""),
        Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{20,}"""),
        Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----"""),
        Regex("""(?i)(?:密码|口令|验证码|校验码)\s*(?:是|为|[:=：])?\s*[A-Za-z0-9!@#$%^&*._-]{4,}"""),
        Regex("""(?<!\d)\d{6}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)""")
    )

    fun sanitizeContent(raw: String): String = raw
        .filterNot(Char::isISOControl)
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(MAX_CONTENT_CHARS)

    fun sanitizeTarget(raw: String): String = raw
        .filterNot(Char::isISOControl)
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(MAX_TARGET_CHARS)

    fun containsLikelySecret(text: String): Boolean =
        secretPatterns.any { it.containsMatchIn(text) }

    fun validateForStorage(content: String, scope: PersonalMemoryScope, target: String): String {
        val clean = sanitizeContent(content)
        if (clean.length < 2) throw PersonalMemoryRejectedException("MEMORY_TOO_SHORT")
        if (containsLikelySecret(clean)) throw PersonalMemoryRejectedException("MEMORY_SENSITIVE_REJECTED")
        if (scope != PersonalMemoryScope.GLOBAL && sanitizeTarget(target).isBlank()) {
            throw PersonalMemoryRejectedException("MEMORY_TARGET_REQUIRED")
        }
        return clean
    }
}

data class PersonalMemoryDeleteResult(
    val document: PersonalMemoryDocument,
    val removed: Int
)

object PersonalMemoryReducer {
    fun upsert(
        document: PersonalMemoryDocument,
        item: PersonalMemoryItem,
        nowMs: Long
    ): PersonalMemoryDocument {
        val clean = PersonalMemoryPolicy.validateForStorage(item.content, item.scope, item.target)
        val target = if (item.scope == PersonalMemoryScope.GLOBAL) "" else PersonalMemoryPolicy.sanitizeTarget(item.target)
        val normalized = item.copy(content = clean, target = target, updatedAtMs = maxOf(nowMs, item.createdAtMs))
        val active = document.items.filter { it.isActive(nowMs) || it.id == normalized.id }
        val duplicate = active.firstOrNull {
            it.id != normalized.id &&
                it.scope == normalized.scope &&
                it.target.equals(normalized.target, ignoreCase = true) &&
                it.content.equals(normalized.content, ignoreCase = true)
        }
        val merged = if (duplicate == null) normalized else normalized.copy(
            id = duplicate.id,
            createdAtMs = duplicate.createdAtMs,
            source = normalized.source.ifBlank { duplicate.source }
        )
        val replacedId = duplicate?.id ?: normalized.id
        val items = (active.filterNot { it.id == replacedId } + merged)
            .sortedWith(compareByDescending<PersonalMemoryItem> { it.updatedAtMs }.thenBy { it.id })
            .take(PersonalMemoryPolicy.MAX_ITEMS)
        return PersonalMemoryDocument(items = items)
    }

    fun delete(
        document: PersonalMemoryDocument,
        id: String
    ): PersonalMemoryDeleteResult {
        val remaining = document.items.filterNot { it.id == id }
        return PersonalMemoryDeleteResult(
            document = document.copy(items = remaining),
            removed = document.items.size - remaining.size
        )
    }

    fun forget(
        document: PersonalMemoryDocument,
        query: String
    ): PersonalMemoryDeleteResult {
        val needle = normalizeForMatch(query)
        if (needle.isBlank()) return PersonalMemoryDeleteResult(document, 0)
        val remaining = document.items.filterNot { item ->
            val haystack = normalizeForMatch("${item.content} ${item.target}")
            haystack.contains(needle) ||
                normalizeForMatch(item.content).split(' ').filter { it.length >= 2 }.any { needle == it }
        }
        return PersonalMemoryDeleteResult(
            document = document.copy(items = remaining),
            removed = document.items.size - remaining.size
        )
    }

    fun pruneExpired(
        document: PersonalMemoryDocument,
        nowMs: Long
    ): PersonalMemoryDocument = document.copy(items = document.items.filter { it.isActive(nowMs) })

    private fun normalizeForMatch(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[\\p{Punct}\\s]+"), " ")
        .trim()
}

data class PersonalMemorySelection(
    val item: PersonalMemoryItem,
    val score: Double
)

object PersonalMemorySelector {
    fun select(
        document: PersonalMemoryDocument,
        query: String,
        nowMs: Long,
        foregroundPackage: String? = null,
        contactName: String? = null,
        limit: Int = 6
    ): List<PersonalMemorySelection> {
        val max = limit.coerceIn(1, 20)
        val queryTokens = tokenizeMemoryQuery(query)
        val normalizedQuery = query.lowercase(Locale.ROOT)
        val normalizedContact = contactName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return document.items.asSequence()
            .filter { it.isActive(nowMs) }
            .filter { item ->
                when (item.scope) {
                    PersonalMemoryScope.GLOBAL -> true
                    PersonalMemoryScope.CONTACT -> {
                        val target = item.target.lowercase(Locale.ROOT)
                        normalizedQuery.contains(target) ||
                            (normalizedContact.isNotBlank() && normalizedContact == target)
                    }
                    PersonalMemoryScope.APP -> {
                        val target = item.target.lowercase(Locale.ROOT)
                        foregroundPackage?.equals(item.target, ignoreCase = true) == true ||
                            normalizedQuery.contains(target) ||
                            (foregroundPackage != null && normalizedQuery.contains(foregroundPackage.lowercase(Locale.ROOT)))
                    }
                }
            }
            .map { item ->
                val searchable = "${item.content} ${item.target}".lowercase(Locale.ROOT)
                val lexical = MemoryQueryRelevance.score(searchable, queryTokens).toDouble()
                val scopeBoost = when (item.scope) {
                    PersonalMemoryScope.GLOBAL -> 2.0
                    PersonalMemoryScope.CONTACT -> if (normalizedContact == item.target.lowercase(Locale.ROOT)) 8.0 else 4.0
                    PersonalMemoryScope.APP -> if (foregroundPackage.equals(item.target, ignoreCase = true)) 9.0 else 4.0
                }
                val sourceBoost = if (item.source == "voice") 1.0 else 0.0
                PersonalMemorySelection(item, lexical + scopeBoost + sourceBoost)
            }
            .filter { selection ->
                queryTokens.isEmpty() ||
                    selection.score > 2.0 ||
                    selection.item.scope != PersonalMemoryScope.GLOBAL
            }
            .sortedWith(
                compareByDescending<PersonalMemorySelection> { it.score }
                    .thenByDescending { it.item.updatedAtMs }
                    .thenBy { it.item.id }
            )
            .take(max)
            .toList()
    }
}

sealed interface PersonalMemoryCommand {
    data class Remember(
        val content: String,
        val scope: PersonalMemoryScope = PersonalMemoryScope.GLOBAL,
        val target: String = ""
    ) : PersonalMemoryCommand

    data class Forget(val query: String) : PersonalMemoryCommand
}

object PersonalMemoryCommandParser {
    private val rememberPrefixes = listOf(
        "请帮我记住", "帮我记住", "请记住", "记住", "记一下", "记下来", "remember that ", "remember "
    ).sortedByDescending(String::length)
    private val forgetPrefixes = listOf(
        "请帮我忘掉", "帮我忘掉", "请忘记", "忘记", "忘掉", "删除记忆", "删掉记忆", "forget "
    ).sortedByDescending(String::length)
    private val scopedPrefix = Regex(
        """^(?:关于)?\s*(联系人|应用|contact|app)\s*[:：]?\s*([^:：,，]{1,80})\s*[:：,，]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): PersonalMemoryCommand? {
        val input = raw.trim().trimEnd('。', '.', '！', '!')
        if (input.isBlank()) return null
        val lower = input.lowercase(Locale.ROOT)
        forgetPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val query = input.substring(prefix.length).trim().trimStart(':', '：', ',', '，').trim()
            return query.takeIf { it.length >= 2 }?.let(PersonalMemoryCommand::Forget)
        }
        rememberPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            var body = input.substring(prefix.length).trim().trimStart(':', '：', ',', '，').trim()
            if (body.length < 2) return null
            val scoped = scopedPrefix.matchEntire(body)
            if (scoped != null) {
                val kind = scoped.groupValues[1].lowercase(Locale.ROOT)
                val scope = if (kind == "联系人" || kind == "contact") {
                    PersonalMemoryScope.CONTACT
                } else {
                    PersonalMemoryScope.APP
                }
                val target = PersonalMemoryPolicy.sanitizeTarget(scoped.groupValues[2])
                val content = PersonalMemoryPolicy.sanitizeContent(scoped.groupValues[3])
                if (target.isNotBlank() && content.length >= 2) {
                    return PersonalMemoryCommand.Remember(content, scope, target)
                }
            }
            body = PersonalMemoryPolicy.sanitizeContent(body)
            return body.takeIf { it.length >= 2 }?.let { PersonalMemoryCommand.Remember(it) }
        }
        return null
    }
}

const val CURRENT_PERSONAL_MEMORY_SCHEMA_VERSION = 1
