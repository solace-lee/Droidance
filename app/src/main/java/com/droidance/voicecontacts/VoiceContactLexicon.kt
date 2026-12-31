// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voicecontacts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType
import java.util.Locale

object VoiceContactLimits {
    const val MAX_IMPORT_BYTES = 2 * 1024 * 1024
    const val MAX_CONTACTS = 20_000
    const val MAX_ALIASES_PER_CONTACT = 40
    const val MAX_PRONUNCIATIONS_PER_CONTACT = 40
    const val MAX_AMBIGUOUS_LINKS = 64
    const val MAX_CORRECTIONS_PER_CONTACT = 64
    private const val MAX_NAME_CHARS = 120
    private const val MAX_ID_CHARS = 64
    private const val MAX_PINYIN_CHARS = 256
    private const val MAX_SOURCE_CHARS = 120

    internal fun clean(value: String, maxChars: Int): String = buildString {
        value.codePoints().forEach { codePoint ->
            if (Character.isISOControl(codePoint)) append(' ') else appendCodePoint(codePoint)
        }
    }.replace(Regex("\\s+"), " ").trim().take(maxChars)

    internal fun cleanName(value: String): String = clean(value, MAX_NAME_CHARS)
    internal fun cleanId(value: String): String = clean(value, MAX_ID_CHARS)
    internal fun cleanPinyin(value: String): String = clean(value, MAX_PINYIN_CHARS)
    internal fun cleanSource(value: String): String = clean(value, MAX_SOURCE_CHARS)
}

@Serializable
enum class VoiceContactImportMode {
    MERGE,
    REPLACE
}

enum class VoiceContactImportReason {
    EMPTY,
    TOO_LARGE,
    INVALID_JSON,
    UNSUPPORTED_SCHEMA,
    MISSING_CONTACTS,
    EMPTY_CONTACTS,
    TOO_MANY_CONTACTS,
    INVALID_CONTACT,
    DUPLICATE_ID
}

class VoiceContactImportException(
    val reason: VoiceContactImportReason,
    val contactIndex: Int? = null
) : IllegalArgumentException(reason.name)

@Serializable
data class VoiceContactAlias(
    val text: String,
    val source: String
)

@Serializable
data class VoiceContactPronunciation(
    val source: String,
    val text: String,
    val full: String,
    val compact: String,
    val initials: String
)

@Serializable
data class VoiceContact(
    val id: String,
    val nickname: String = "",
    val remark: String = "",
    val displayName: String,
    val aliases: List<VoiceContactAlias> = emptyList(),
    val pronunciations: List<VoiceContactPronunciation> = emptyList(),
    val needsReview: Boolean = false,
    val ambiguousWith: List<String> = emptyList()
)

@Serializable
data class VoiceContactCorrection(
    val contactId: String,
    val alias: String,
    val compactPinyin: String,
    val initials: String,
    val createdAtMs: Long,
    val useCount: Int = 1
)

@Serializable
data class VoiceContactLexiconStats(
    val source: String = "",
    val generatedAt: String = "",
    val importedAtMs: Long = 0L,
    val lastMode: VoiceContactImportMode? = null,
    val contactCount: Int = 0,
    val aliasCount: Int = 0,
    val pronunciationCount: Int = 0,
    val ambiguousGroupCount: Int = 0,
    val ambiguousContactCount: Int = 0,
    val needsReviewCount: Int = 0,
    val correctionCount: Int = 0
)

@Serializable
data class VoiceContactLexiconState(
    val schemaVersion: Int = CURRENT_VOICE_CONTACT_SCHEMA_VERSION,
    val contacts: List<VoiceContact> = emptyList(),
    val corrections: List<VoiceContactCorrection> = emptyList(),
    val stats: VoiceContactLexiconStats? = null
) {
    val summary: VoiceContactSummary
        get() = VoiceContactSummary(
            contactCount = stats?.contactCount ?: contacts.size,
            aliasCount = stats?.aliasCount ?: contacts.sumOf { it.aliases.size },
            pronunciationCount = stats?.pronunciationCount ?: contacts.sumOf { it.pronunciations.size },
            ambiguousGroupCount = stats?.ambiguousGroupCount ?: 0,
            ambiguousContactCount = stats?.ambiguousContactCount
                ?: contacts.count { it.ambiguousWith.isNotEmpty() },
            needsReviewCount = stats?.needsReviewCount ?: contacts.count { it.needsReview },
            correctionCount = corrections.size,
            source = stats?.source.orEmpty(),
            importedAtMs = stats?.importedAtMs?.takeIf { it > 0L }
        )
}

data class VoiceContactSummary(
    val contactCount: Int = 0,
    val aliasCount: Int = 0,
    val pronunciationCount: Int = 0,
    val ambiguousGroupCount: Int = 0,
    val ambiguousContactCount: Int = 0,
    val needsReviewCount: Int = 0,
    val correctionCount: Int = 0,
    val source: String = "",
    val importedAtMs: Long? = null
) {
    val isEmpty: Boolean get() = contactCount == 0
}

data class VoiceContactImportPreview(
    val source: String,
    val generatedAt: String,
    val contactCount: Int,
    val aliasCount: Int,
    val pronunciationCount: Int,
    val ambiguousGroupCount: Int,
    val ambiguousContactCount: Int,
    val needsReviewCount: Int
)

data class ParsedVoiceContactImport(
    val contacts: List<VoiceContact>,
    val source: String,
    val generatedAt: String,
    val ambiguousGroupCount: Int
) {
    val preview: VoiceContactImportPreview
        get() = VoiceContactImportPreview(
            source = source,
            generatedAt = generatedAt,
            contactCount = contacts.size,
            aliasCount = contacts.sumOf { it.aliases.size },
            pronunciationCount = contacts.sumOf { it.pronunciations.size },
            ambiguousGroupCount = ambiguousGroupCount,
            ambiguousContactCount = contacts.count { it.ambiguousWith.isNotEmpty() },
            needsReviewCount = contacts.count { it.needsReview }
        )
}

object VoiceContactDictionary {
    private val json = Json {
        isLenient = false
        ignoreUnknownKeys = true
    }

    fun parse(content: String): ParsedVoiceContactImport {
        val normalizedContent = content.removePrefix("\uFEFF")
        val bytes = normalizedContent.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || normalizedContent.isBlank()) {
            throw VoiceContactImportException(VoiceContactImportReason.EMPTY)
        }
        if (bytes.size > VoiceContactLimits.MAX_IMPORT_BYTES) {
            throw VoiceContactImportException(VoiceContactImportReason.TOO_LARGE)
        }
        val root = runCatching { json.parseToJsonElement(normalizedContent) as? JsonObject }
            .getOrNull()
            ?: throw VoiceContactImportException(VoiceContactImportReason.INVALID_JSON)
        val schemaVersion = (root["schema_version"] as? JsonPrimitive)?.intOrNull
        if (schemaVersion != 1) {
            throw VoiceContactImportException(VoiceContactImportReason.UNSUPPORTED_SCHEMA)
        }
        val rawContacts = root["contacts"] as? JsonArray
            ?: throw VoiceContactImportException(VoiceContactImportReason.MISSING_CONTACTS)
        if (rawContacts.isEmpty()) {
            throw VoiceContactImportException(VoiceContactImportReason.EMPTY_CONTACTS)
        }
        if (rawContacts.size > VoiceContactLimits.MAX_CONTACTS) {
            throw VoiceContactImportException(VoiceContactImportReason.TOO_MANY_CONTACTS)
        }
        val seenIds = hashSetOf<String>()
        val contacts = rawContacts.mapIndexed { index, element ->
            val obj = element as? JsonObject
                ?: throw VoiceContactImportException(VoiceContactImportReason.INVALID_CONTACT, index)
            val contact = parseContact(obj, index)
            if (!seenIds.add(contact.id)) {
                throw VoiceContactImportException(VoiceContactImportReason.DUPLICATE_ID, index)
            }
            contact
        }
        val source = optionalString(root, "source", null, VoiceContactLimits::cleanSource)
        val generatedAt = optionalString(root, "generated_at", null) {
            VoiceContactLimits.clean(it, 64)
        }
        val ambiguousGroupCount = (root["ambiguous_groups"] as? JsonArray)?.size
            ?: contacts.map { it.ambiguousWith.sorted().joinToString("|") }
                .filter(String::isNotBlank)
                .distinct()
                .size
        return ParsedVoiceContactImport(
            contacts = contacts,
            source = source,
            generatedAt = generatedAt,
            ambiguousGroupCount = ambiguousGroupCount
        )
    }

    fun decodeState(content: String): VoiceContactLexiconState {
        val state = json.decodeFromString<VoiceContactLexiconState>(content)
        require(state.schemaVersion == CURRENT_VOICE_CONTACT_SCHEMA_VERSION) {
            "Unsupported voice contact schema"
        }
        require(state.contacts.size <= VoiceContactLimits.MAX_CONTACTS) {
            "Voice contact count exceeds limit"
        }
        require(state.contacts.map(VoiceContact::id).distinct().size == state.contacts.size) {
            "Voice contact ids must be unique"
        }
        return state
    }

    private fun parseContact(obj: JsonObject, index: Int): VoiceContact {
        fun invalid(): Nothing =
            throw VoiceContactImportException(VoiceContactImportReason.INVALID_CONTACT, index)

        val rawId = obj["id"] as? JsonPrimitive ?: invalid()
        if (rawId is JsonNull || (!rawId.isString && rawId.content.toLongOrNull() == null)) invalid()
        val id = VoiceContactLimits.cleanId(rawId.content)
        if (id.isBlank() || !id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}"))) invalid()

        val nickname = optionalString(obj, "nickname", index, VoiceContactLimits::cleanName)
        val remark = optionalString(obj, "remark", index, VoiceContactLimits::cleanName)
        val rawDisplayName = optionalString(obj, "display_name", index, VoiceContactLimits::cleanName)

        val aliases = linkedMapOf<String, VoiceContactAlias>()
        fun addAlias(text: String, source: String) {
            val cleaned = VoiceContactLimits.cleanName(text)
            val normalized = VoiceContactText.normalizeText(cleaned)
            if (normalized.isNotEmpty() && aliases.size < VoiceContactLimits.MAX_ALIASES_PER_CONTACT) {
                aliases.putIfAbsent(
                    normalized,
                    VoiceContactAlias(cleaned, VoiceContactLimits.cleanSource(source).ifBlank { "alias" })
                )
            }
        }
        when (val rawAliases = obj["aliases"]) {
            null -> Unit
            is JsonArray -> rawAliases.forEach { element ->
                val aliasObj = element as? JsonObject ?: invalid()
                val text = requiredString(aliasObj, "text", index, VoiceContactLimits::cleanName)
                val source = optionalString(aliasObj, "source", index, VoiceContactLimits::cleanSource)
                    .ifBlank { "alias" }
                addAlias(text, source)
            }
            else -> invalid()
        }
        val displayName = rawDisplayName.ifBlank { remark }.ifBlank { nickname }
            .ifBlank { aliases.values.firstOrNull()?.text.orEmpty() }
        if (displayName.isBlank()) invalid()
        if (nickname.isNotBlank()) addAlias(nickname, "nickname")
        if (remark.isNotBlank()) addAlias(remark, "remark")
        addAlias(displayName, if (displayName == remark) "remark" else "display_name")

        val pronunciations = linkedMapOf<String, VoiceContactPronunciation>()
        fun addPronunciation(
            source: String,
            text: String,
            full: String,
            compact: String,
            initials: String
        ) {
            val cleanText = VoiceContactLimits.cleanName(text)
            if (cleanText.isBlank()) return
            val derived = VoiceContactPinyin.describe(cleanText)
            val cleanCompact = VoiceContactPinyin.normalizeCompact(compact)
                .ifBlank { derived.compact }
            val key = VoiceContactText.normalizeText(cleanText) + "\u0000" + cleanCompact
            if (cleanCompact.isNotBlank() &&
                pronunciations.size < VoiceContactLimits.MAX_PRONUNCIATIONS_PER_CONTACT
            ) {
                pronunciations.putIfAbsent(
                    key,
                    VoiceContactPronunciation(
                        source = VoiceContactLimits.cleanSource(source).ifBlank { "alias" },
                        text = cleanText,
                        full = VoiceContactLimits.cleanPinyin(full).ifBlank { derived.full },
                        compact = cleanCompact,
                        initials = VoiceContactPinyin.normalizeInitials(initials)
                            .ifBlank { derived.initials }
                    )
                )
            }
        }
        when (val rawPronunciations = obj["pronunciations"]) {
            null -> Unit
            is JsonArray -> rawPronunciations.forEach { element ->
                val pronObj = element as? JsonObject ?: invalid()
                val text = requiredString(pronObj, "text", index, VoiceContactLimits::cleanName)
                addPronunciation(
                    source = optionalString(
                        pronObj, "source", index, VoiceContactLimits::cleanSource
                    ).ifBlank { "alias" },
                    text = text,
                    full = optionalString(pronObj, "full", index, VoiceContactLimits::cleanPinyin),
                    compact = optionalString(
                        pronObj, "compact", index, VoiceContactLimits::cleanPinyin
                    ),
                    initials = optionalString(
                        pronObj, "initials", index, VoiceContactLimits::cleanPinyin
                    )
                )
            }
            else -> invalid()
        }
        aliases.values.forEach { alias ->
            val hasPronunciation = pronunciations.values.any {
                VoiceContactText.normalizeText(it.text) == VoiceContactText.normalizeText(alias.text)
            }
            if (!hasPronunciation) {
                addPronunciation(alias.source, alias.text, "", "", "")
            }
        }
        val needsReview = when (val value = obj["needs_review"]) {
            null -> false
            is JsonPrimitive -> value.booleanOrNull ?: invalid()
            else -> invalid()
        }
        val ambiguousWith = mutableListOf<String>()
        when (val rawAmbiguous = obj["ambiguous_with"]) {
            null -> Unit
            is JsonArray -> rawAmbiguous.forEach { element ->
                val primitive = element as? JsonPrimitive ?: invalid()
                val otherId = VoiceContactLimits.cleanId(primitive.content)
                if (otherId.isNotBlank() &&
                    otherId != id &&
                    otherId !in ambiguousWith &&
                    ambiguousWith.size < VoiceContactLimits.MAX_AMBIGUOUS_LINKS
                ) {
                    ambiguousWith += otherId
                }
            }
            else -> invalid()
        }
        return VoiceContact(
            id = id,
            nickname = nickname,
            remark = remark,
            displayName = displayName,
            aliases = aliases.values.toList(),
            pronunciations = pronunciations.values.toList(),
            needsReview = needsReview,
            ambiguousWith = ambiguousWith
        )
    }

    private fun optionalString(
        obj: JsonObject,
        key: String,
        index: Int?,
        transform: (String) -> String
    ): String {
        val element = obj[key] ?: return ""
        if (element !is JsonPrimitive || !element.isString) {
            if (index != null) {
                throw VoiceContactImportException(VoiceContactImportReason.INVALID_CONTACT, index)
            }
            throw VoiceContactImportException(VoiceContactImportReason.INVALID_JSON)
        }
        return transform(element.content)
    }

    private fun requiredString(
        obj: JsonObject,
        key: String,
        index: Int,
        transform: (String) -> String
    ): String {
        val element = obj[key]
        if (element !is JsonPrimitive || !element.isString) {
            throw VoiceContactImportException(VoiceContactImportReason.INVALID_CONTACT, index)
        }
        return transform(element.content)
    }
}

object VoiceContactLexiconReducer {
    fun import(
        state: VoiceContactLexiconState,
        parsed: ParsedVoiceContactImport,
        mode: VoiceContactImportMode,
        nowMs: Long
    ): VoiceContactLexiconState {
        val merged = linkedMapOf<String, VoiceContact>()
        if (mode == VoiceContactImportMode.MERGE) {
            state.contacts.forEach { merged[it.id] = it }
        }
        parsed.contacts.forEach { merged[it.id] = it }
        val contacts = merged.values.toList()
        val contactIds = contacts.mapTo(hashSetOf(), VoiceContact::id)
        val corrections = state.corrections
            .filter { it.contactId in contactIds }
            .distinctBy { it.contactId to VoiceContactText.normalizeText(it.alias) }
        val preview = parsed.preview.copy(
            contactCount = contacts.size,
            aliasCount = contacts.sumOf { it.aliases.size },
            pronunciationCount = contacts.sumOf { it.pronunciations.size },
            ambiguousContactCount = contacts.count { it.ambiguousWith.isNotEmpty() },
            needsReviewCount = contacts.count { it.needsReview }
        )
        return VoiceContactLexiconState(
            contacts = contacts,
            corrections = corrections,
            stats = VoiceContactLexiconStats(
                source = parsed.source,
                generatedAt = parsed.generatedAt,
                importedAtMs = nowMs,
                lastMode = mode,
                contactCount = preview.contactCount,
                aliasCount = preview.aliasCount,
                pronunciationCount = preview.pronunciationCount,
                ambiguousGroupCount = preview.ambiguousGroupCount,
                ambiguousContactCount = preview.ambiguousContactCount,
                needsReviewCount = preview.needsReviewCount,
                correctionCount = corrections.size
            )
        )
    }

    fun recordCorrection(
        state: VoiceContactLexiconState,
        contactId: String,
        alias: String,
        nowMs: Long
    ): Pair<VoiceContactLexiconState, VoiceContactCorrection>? {
        val contact = state.contacts.firstOrNull { it.id == contactId } ?: return null
        val cleanAlias = VoiceContactLimits.cleanName(alias)
        val normalizedAlias = VoiceContactText.normalizeText(cleanAlias)
        if (normalizedAlias.isBlank()) return null
        val described = VoiceContactPinyin.describe(cleanAlias)
        val ownCorrections = state.corrections.filter { it.contactId == contact.id }
        val existing = ownCorrections.firstOrNull {
            VoiceContactText.normalizeText(it.alias) == normalizedAlias
        }
        val correction = if (existing != null) {
            existing.copy(useCount = existing.useCount + 1)
        } else {
            VoiceContactCorrection(
                contactId = contact.id,
                alias = cleanAlias,
                compactPinyin = described.compact,
                initials = described.initials,
                createdAtMs = nowMs,
                useCount = 1
            )
        }
        val otherCorrections = state.corrections.filterNot { it.contactId == contact.id }
        val updatedOwn = if (existing != null) {
            ownCorrections.map { if (it === existing) correction else it }
        } else {
            (ownCorrections + correction).sortedWith(
                compareByDescending<VoiceContactCorrection> { it.useCount }
                    .thenByDescending { it.createdAtMs }
            ).take(VoiceContactLimits.MAX_CORRECTIONS_PER_CONTACT)
        }
        val mergedCorrections = otherCorrections + updatedOwn
        val baseStats = state.stats ?: VoiceContactLexiconStats(
            contactCount = state.contacts.size,
            aliasCount = state.contacts.sumOf { it.aliases.size },
            pronunciationCount = state.contacts.sumOf { it.pronunciations.size },
            ambiguousContactCount = state.contacts.count { it.ambiguousWith.isNotEmpty() },
            needsReviewCount = state.contacts.count { it.needsReview }
        )
        return state.copy(
            corrections = mergedCorrections,
            stats = baseStats.copy(correctionCount = mergedCorrections.size)
        ) to correction
    }

    fun clear(): VoiceContactLexiconState = VoiceContactLexiconState()
}

object VoiceContactText {
    fun normalizeText(value: String): String = buildString {
        value.codePoints().forEach { codePoint ->
            if (Character.isLetterOrDigit(codePoint)) {
                appendCodePoint(Character.toLowerCase(codePoint))
            }
        }
    }

    fun isHanOnly(value: String): Boolean {
        var found = false
        val iterator = value.codePoints().iterator()
        while (iterator.hasNext()) {
            val codePoint = iterator.nextInt()
            if (Character.isLetter(codePoint)) {
                if (Character.UnicodeScript.of(codePoint) != Character.UnicodeScript.HAN) return false
                found = true
            } else if (!Character.isWhitespace(codePoint) && !Character.isISOControl(codePoint)) {
                return false
            }
        }
        return found
    }

    fun isAsciiAlphanumeric(value: String): Boolean =
        value.isNotBlank() && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
}

data class VoiceContactPinyinDescription(
    val full: String,
    val compact: String,
    val initials: String,
    val syllables: List<String>
)

object VoiceContactPinyin {
    private val format = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    fun describe(value: String): VoiceContactPinyinDescription {
        val syllables = mutableListOf<String>()
        val initials = StringBuilder()
        value.codePoints().forEach { codePoint ->
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                val syllable = runCatching {
                    PinyinHelper.toHanyuPinyinStringArray(codePoint.toChar(), format)
                }.getOrNull()?.firstOrNull()?.let(::normalizeCompact).orEmpty()
                if (syllable.isNotBlank()) {
                    syllables += syllable
                    initials.append(syllable.first())
                }
            } else if (Character.isLetterOrDigit(codePoint)) {
                val text = String(Character.toChars(codePoint)).lowercase(Locale.ROOT)
                syllables += text
                initials.append(text.first())
            }
        }
        return VoiceContactPinyinDescription(
            full = syllables.joinToString(" "),
            compact = syllables.joinToString(""),
            initials = initials.toString(),
            syllables = syllables
        )
    }

    fun normalizeCompact(value: String): String {
        val lower = value.lowercase(Locale.ROOT)
            .replace('ü', 'v')
        return buildString {
            lower.codePoints().forEach { codePoint ->
                when {
                    codePoint in 'a'.code..'z'.code -> append(codePoint.toChar())
                    codePoint in '0'.code..'9'.code -> append(codePoint.toChar())
                }
            }
        }
    }

    fun normalizeInitials(value: String): String =
        value.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }
}

const val CURRENT_VOICE_CONTACT_SCHEMA_VERSION = 1
