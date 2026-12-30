// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import java.io.File
import java.util.Locale
import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

enum class WakeWordIssue {
    EMPTY,
    TOO_SHORT,
    TOO_LONG,
    UNSUPPORTED_CHARACTER,
    UNKNOWN_ENGLISH_WORD,
    UNSUPPORTED_SOUND
}

class WakeWordValidationException(
    val issue: WakeWordIssue,
    val detail: String = ""
) : IllegalArgumentException("Invalid wake word: $issue $detail")

/**
 * Converts user-facing text into the token/phoneme format required by the bundled
 * sherpa-onnx Chinese+English keyword spotting model.
 */
class WakeWordTokenizer internal constructor(
    private val validTokens: Set<String>,
    private val englishLookup: (Set<String>) -> Map<String, List<String>>
) {
    private sealed interface Part {
        data class Han(val text: String) : Part
        data class Word(val text: String) : Part
    }

    fun encode(phrase: String): String {
        val clean = WakeWordSettings.normalizePhrase(phrase)
        if (clean.isBlank()) throw WakeWordValidationException(WakeWordIssue.EMPTY)
        val codePoints = clean.codePoints().toArray().size
        if (codePoints < 2) throw WakeWordValidationException(WakeWordIssue.TOO_SHORT)
        if (codePoints > WakeWordSettings.MAX_CHARS) {
            throw WakeWordValidationException(WakeWordIssue.TOO_LONG)
        }

        val parts = lex(clean)
        val words = parts.filterIsInstance<Part.Word>().mapTo(linkedSetOf()) { it.text }
        val phones = if (words.isEmpty()) emptyMap() else englishLookup(words)
        val tokens = mutableListOf<String>()

        fun add(token: String) {
            if (token !in validTokens) {
                throw WakeWordValidationException(WakeWordIssue.UNSUPPORTED_SOUND, token)
            }
            tokens += token
        }

        for (part in parts) {
            when (part) {
                is Part.Han -> pinyinTokens(part.text).forEach(::add)
                is Part.Word -> {
                    val values = phones[part.text]
                        ?: throw WakeWordValidationException(
                            WakeWordIssue.UNKNOWN_ENGLISH_WORD,
                            part.text
                        )
                    if (values.isEmpty()) {
                        throw WakeWordValidationException(
                            WakeWordIssue.UNKNOWN_ENGLISH_WORD,
                            part.text
                        )
                    }
                    values.forEach(::add)
                }
            }
        }
        if (tokens.size < 2) throw WakeWordValidationException(WakeWordIssue.TOO_SHORT)
        if (tokens.size > 48) throw WakeWordValidationException(WakeWordIssue.TOO_LONG)

        val label = clean.replace(Regex("\\s+"), "_")
        return tokens.joinToString(" ") + " @" + label
    }

    private fun lex(phrase: String): List<Part> {
        val result = mutableListOf<Part>()
        val word = StringBuilder()
        fun flushWord() {
            if (word.isNotEmpty()) {
                result += Part.Word(word.toString().uppercase(Locale.ROOT))
                word.setLength(0)
            }
        }
        phrase.codePoints().forEach { codePoint ->
            when {
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN -> {
                    flushWord()
                    result += Part.Han(String(Character.toChars(codePoint)))
                }
                codePoint in 'A'.code..'Z'.code || codePoint in 'a'.code..'z'.code -> {
                    word.appendCodePoint(codePoint)
                }
                Character.isWhitespace(codePoint) || codePoint == '\''.code || codePoint == '-'.code -> {
                    flushWord()
                }
                else -> throw WakeWordValidationException(
                    WakeWordIssue.UNSUPPORTED_CHARACTER,
                    String(Character.toChars(codePoint))
                )
            }
        }
        flushWord()
        return result
    }

    private fun pinyinTokens(han: String): List<String> {
        val syllables = runCatching {
            PinyinHelper.toHanyuPinyinStringArray(han[0], PINYIN_FORMAT)
        }.getOrNull()
        val syllable = syllables?.firstOrNull()?.lowercase(Locale.ROOT)
            ?.map { PINYIN_THIRD_TONE[it] ?: it }
            ?.joinToString("")
            ?.takeIf(String::isNotBlank)
            ?: throw WakeWordValidationException(WakeWordIssue.UNSUPPORTED_SOUND, han)
        val initial = TWO_LETTER_INITIALS.firstOrNull {
            syllable.length > it.length && syllable.startsWith(it)
        } ?: syllable.firstOrNull()?.toString()?.takeIf {
            it.length < syllable.length && it[0] in ONE_LETTER_INITIALS
        }
        val final = if (initial == null) syllable else syllable.removePrefix(initial)
        return listOfNotNull(initial, final.takeIf(String::isNotBlank))
    }

    companion object {
        private val TWO_LETTER_INITIALS = listOf("zh", "ch", "sh")
        private const val ONE_LETTER_INITIALS = "bpmfdtnlgkhjqxrzcsyw"
        // Pinyin4j emits breve vowels for the third tone; the KWS model uses carons.
        private val PINYIN_THIRD_TONE = mapOf(
            '\u0103' to '\u01ce',
            '\u0115' to '\u011b',
            '\u012d' to '\u01d0',
            '\u014f' to '\u01d2',
            '\u016d' to '\u01d4'
        )
        private val PINYIN_FORMAT = HanyuPinyinOutputFormat().apply {
            caseType = HanyuPinyinCaseType.LOWERCASE
            toneType = HanyuPinyinToneType.WITH_TONE_MARK
            vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
        }

        fun fromFiles(tokensFile: File, englishPhoneFile: File): WakeWordTokenizer {
            val tokens = tokensFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.mapNotNull { line ->
                    line.trim().split(Regex("\\s+"), limit = 2).firstOrNull()
                        ?.takeIf(String::isNotBlank)
                }.toHashSet()
            }
            require(tokens.size >= 20) { "Wake word token vocabulary is empty" }
            return WakeWordTokenizer(tokens) { wanted ->
                val found = linkedMapOf<String, List<String>>()
                val remaining = wanted.toMutableSet()
                englishPhoneFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { raw ->
                        if (remaining.isEmpty()) return@forEach
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith(";;;")) return@forEach
                        val fields = line.split(Regex("\\s+"))
                        if (fields.size < 2) return@forEach
                        val word = fields[0].substringBefore('(').uppercase(Locale.ROOT)
                        if (word in remaining) {
                            found[word] = fields.drop(1)
                            remaining.remove(word)
                        }
                    }
                }
                found
            }
        }
    }
}
