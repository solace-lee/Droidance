// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import java.util.Locale

enum class WakeDraftAction { NONE, CANCEL, RESTART, SEND }

enum class WakeEditKind {
    REPLACED,
    REMOVED_LAST,
    CLEARED,
    AWAITING_CORRECTION,
    NO_MATCH,
    EDITED,
    CANCELLED
}

data class WakeEditFeedback(
    val kind: WakeEditKind,
    val before: String? = null,
    val after: String? = null,
    val detail: String? = null
)

data class WakeTextHighlight(val start: Int, val endExclusive: Int) {
    init {
        require(start >= 0 && endExclusive >= start) { "Invalid transcript highlight" }
    }
}

data class WakeTranscriptDraft(
    val segments: List<String> = emptyList(),
    val awaitingCorrection: Boolean = false,
    val highlight: WakeTextHighlight? = null,
    val feedback: WakeEditFeedback? = null
) {
    val text: String get() = joinSegments(segments)
    val isEmpty: Boolean get() = text.isBlank()

    companion object {
        fun joinSegments(segments: List<String>): String =
            segments.map(String::trim).filter(String::isNotEmpty).joinToString(" ")
    }
}

data class WakeTranscriptUpdate(
    val draft: WakeTranscriptDraft,
    val action: WakeDraftAction = WakeDraftAction.NONE
)

/**
 * Deterministic local editor for the live wake-word dictation draft.
 *
 * Only complete, finalized speech segments are interpreted as edit commands so partial ASR
 * hypotheses can never delete or rewrite text. High-confidence commands (cancel, retry, undo,
 * "not X, but Y", and self-corrections with 不对/说错了) are handled locally. Broad "把 X 改成 Y"
 * edits only apply when X already exists in the draft; otherwise the phrase stays normal content.
 */
object WakeTranscriptEditor {
    private val cancelCommands = setOf(
        "取消", "取消吧", "算了", "算了吧", "不用了", "不做了", "停止", "停止监听",
        "结束", "结束对话", "退出", "退出对话", "没事了", "没有事了", "没有了",
        "不用了谢谢", "再见", "cancel", "cancel it", "never mind", "stop",
        "exit", "done", "goodbye", "that's all", "that is all"
    )
    private val restartCommands = setOf(
        "重说", "重来", "全部重来", "重新说", "重新说一遍", "清空重说", "清除重说",
        "重新开始", "start over", "restart", "retry", "try again"
    )
    private val sendCommands = setOf(
        "发送", "发送吧", "确认", "确认发送", "执行", "就这样", "发出",
        "send", "send it", "confirm", "go ahead"
    )
    private val undoCommands = setOf(
        "撤销", "撤回", "撤销上一句", "撤回上一句", "删掉上一句", "删除上一句",
        "撤销刚才的", "撤回刚才的", "删掉刚才的", "删除刚才的",
        "undo", "undo last", "remove last"
    )
    private val dropPrefixCommands = setOf(
        "取消前面的", "取消前面", "取消前面的输入", "取消前半句", "前面取消", "前面不算",
        "前面说的不算", "删掉前面的", "删除前面的", "去掉前面的", "不要前面的",
        "只保留最后一句", "只保留后面", "只要后面",
        "drop the first part", "remove the first part", "only keep the last part"
    )

    private val explicitReplace = Regex(
        """^(?:把|将)?\s*(?:刚才|前面|上面|之前|我说的|上一句)(?:说的|的)?\s*(.+?)\s*(?:改成|改为|换成|替换成|修改为)\s*(.+)$"""
    )
    private val notBut = Regex(
        """^(?:不是|并非)\s*(.+?)\s*(?:[，,\s]+(?:而是|是|应该是)|而是)\s*(.+)$"""
    )
    private val implicitReplace = Regex(
        """^(?:把|将)\s*(.+?)\s*(?:改成|改为|换成|替换成|修改为)\s*(.+)$"""
    )
    private val plainReplace = Regex(
        """^(.+?)\s*(?:改成|改为|换成|替换成|修改为)\s*(.+)$"""
    )
    private val naturalMarker = Regex("""(?:(?<!对)不对(?!起|对|吗)|说错了|错了(?!吗))""")

    fun acceptSegment(draft: WakeTranscriptDraft, rawSegment: String): WakeTranscriptUpdate {
        val segment = rawSegment.trim()
        if (segment.isEmpty()) return WakeTranscriptUpdate(draft)
        val command = commandKey(segment)

        if (command in cancelCommands) {
            return WakeTranscriptUpdate(
                draft = WakeTranscriptDraft(
                    awaitingCorrection = false,
                    feedback = WakeEditFeedback(WakeEditKind.CANCELLED)
                ),
                action = WakeDraftAction.CANCEL
            )
        }
        if (command in restartCommands) {
            return WakeTranscriptUpdate(
                draft = WakeTranscriptDraft(feedback = WakeEditFeedback(WakeEditKind.CLEARED)),
                action = WakeDraftAction.RESTART
            )
        }
        if (command in sendCommands && !draft.isEmpty) {
            return WakeTranscriptUpdate(draft.copy(feedback = null), WakeDraftAction.SEND)
        }
        if (command in undoCommands && !draft.isEmpty) {
            return WakeTranscriptUpdate(undo(draft))
        }
        if (command in dropPrefixCommands && !draft.isEmpty) {
            return WakeTranscriptUpdate(dropPrefix(draft))
        }

        if (draft.awaitingCorrection) {
            return WakeTranscriptUpdate(
                draft.copy(
                    segments = listOf(segment),
                    awaitingCorrection = false,
                    highlight = WakeTextHighlight(0, segment.length),
                    feedback = WakeEditFeedback(WakeEditKind.REPLACED, after = segment)
                )
            )
        }

        explicitReplace.matchEntire(stripTrailing(segment))?.let { match ->
            val old = cleanTarget(match.groupValues[1])
            val replacement = cleanTarget(match.groupValues[2])
            if (old.isNotEmpty() && replacement.isNotEmpty()) {
                val replaced = replaceLastOccurrence(draft, old, replacement)
                return WakeTranscriptUpdate(
                    replaced?.draft ?: draft.copy(
                        awaitingCorrection = false,
                        highlight = null,
                        feedback = WakeEditFeedback(WakeEditKind.NO_MATCH, before = old)
                    )
                )
            }
        }

        notBut.matchEntire(stripTrailing(segment))?.let { match ->
            val old = cleanTarget(match.groupValues[1])
            val replacement = cleanTarget(match.groupValues[2])
            if (old.isNotEmpty() && replacement.isNotEmpty()) {
                val replaced = replaceLastOccurrence(draft, old, replacement)
                    ?: replaceLastClause(draft, replacement, old)
                return WakeTranscriptUpdate(replaced.draft)
            }
        }

        implicitReplace.matchEntire(stripTrailing(segment))?.let { match ->
            val old = cleanTarget(match.groupValues[1])
            val replacement = cleanTarget(match.groupValues[2])
            if (old.isNotEmpty() && replacement.isNotEmpty()) {
                replaceLastOccurrence(draft, old, replacement)?.let {
                    return WakeTranscriptUpdate(it.draft)
                }
            }
        }

        plainReplace.matchEntire(stripTrailing(segment))?.let { match ->
            val old = cleanTarget(match.groupValues[1])
            val replacement = cleanTarget(match.groupValues[2])
            if (old.isNotEmpty() && replacement.isNotEmpty()) {
                replaceLastOccurrence(draft, old, replacement)?.let {
                    return WakeTranscriptUpdate(it.draft)
                }
            }
        }

        return applyNaturalCorrection(draft, segment) ?: WakeTranscriptUpdate(
            appendSegment(draft, segment)
        )
    }

    fun acceptEditedText(draft: WakeTranscriptDraft, rawText: String): WakeTranscriptDraft {
        val text = rawText.trim().replace(Regex("\\s+"), " ").take(MAX_DRAFT_CHARS)
        return WakeTranscriptDraft(
            segments = if (text.isBlank()) emptyList() else listOf(text),
            awaitingCorrection = false,
            highlight = null,
            feedback = WakeEditFeedback(WakeEditKind.EDITED)
        )
    }

    fun undo(draft: WakeTranscriptDraft): WakeTranscriptDraft {
        if (draft.isEmpty) {
            return draft.copy(feedback = WakeEditFeedback(WakeEditKind.NO_MATCH, detail = "empty"))
        }
        val last = draft.segments.last()
        val (prefix, removed) = splitLastClause(last)
        val nextSegments = buildList {
            addAll(draft.segments.dropLast(1))
            if (prefix.isNotBlank()) add(prefix)
        }
        val nextText = WakeTranscriptDraft.joinSegments(nextSegments)
        return WakeTranscriptDraft(
            segments = nextSegments,
            awaitingCorrection = false,
            highlight = null,
            feedback = WakeEditFeedback(
                kind = WakeEditKind.REMOVED_LAST,
                before = removed,
                after = nextText.ifBlank { null }
            )
        )
    }

    fun clear(
        draft: WakeTranscriptDraft,
        kind: WakeEditKind = WakeEditKind.CLEARED
    ): WakeTranscriptDraft = WakeTranscriptDraft(feedback = WakeEditFeedback(kind))

    private fun dropPrefix(draft: WakeTranscriptDraft): WakeTranscriptDraft {
        if (draft.segments.isEmpty()) return draft
        val lastSegment = draft.segments.last()
        val (prefix, kept) = splitLastClause(lastSegment)
        val removedSegments = buildList {
            addAll(draft.segments.dropLast(1))
            if (prefix.isNotBlank()) add(prefix)
        }
        val removedText = WakeTranscriptDraft.joinSegments(removedSegments)
        if (removedText.isBlank()) {
            return WakeTranscriptDraft(feedback = WakeEditFeedback(WakeEditKind.CLEARED))
        }
        return WakeTranscriptDraft(
            segments = listOf(kept),
            awaitingCorrection = false,
            highlight = WakeTextHighlight(0, kept.length),
            feedback = WakeEditFeedback(
                kind = WakeEditKind.REMOVED_LAST,
                before = removedText,
                after = kept
            )
        )
    }

    fun displayText(draft: WakeTranscriptDraft, interim: String): String {
        val stable = draft.text
        val tail = interim.trim()
        return when {
            stable.isBlank() -> tail
            tail.isBlank() -> stable
            else -> "$stable $tail"
        }
    }

    private fun applyNaturalCorrection(
        draft: WakeTranscriptDraft,
        segment: String
    ): WakeTranscriptUpdate? {
        val marker = naturalMarker.find(segment) ?: return null
        val beforeRaw = segment.substring(0, marker.range.first)
            .trim()
            .trimEnd(*CLAUSE_SEPARATORS)
        val afterRaw = cleanTarget(segment.substring(marker.range.last + 1))
        val (prefix, wrongClause) = if (beforeRaw.isBlank()) {
            "" to lastClauseOfDraft(draft)
        } else {
            splitLastClause(beforeRaw)
        }

        if (beforeRaw.isBlank()) {
            if (!draft.isEmpty) {
                if (afterRaw.isNotEmpty()) {
                    val replaced = replaceLastClause(draft, afterRaw, wrongClause.takeIf(String::isNotBlank))
                    return WakeTranscriptUpdate(replaced.draft)
                }
                val base = removeLastClause(draft)
                return WakeTranscriptUpdate(
                    base.copy(
                        awaitingCorrection = true,
                        highlight = null,
                        feedback = WakeEditFeedback(
                            WakeEditKind.AWAITING_CORRECTION,
                            before = wrongClause.takeIf(String::isNotBlank)
                        )
                    )
                )
            }
            if (afterRaw.isNotEmpty()) {
                val clean = appendSegment(WakeTranscriptDraft(), afterRaw, WakeEditFeedback(
                    WakeEditKind.REPLACED,
                    before = marker.value,
                    after = afterRaw
                ))
                return WakeTranscriptUpdate(clean)
            }
            return null
        }

        var base = draft
        if (prefix.isNotBlank()) {
            base = appendSegment(base.copy(highlight = null, feedback = null), prefix)
        }
        if (afterRaw.isEmpty()) {
            return WakeTranscriptUpdate(
                base.copy(
                    awaitingCorrection = true,
                    highlight = null,
                    feedback = WakeEditFeedback(
                        WakeEditKind.AWAITING_CORRECTION,
                        before = wrongClause.takeIf(String::isNotBlank)
                    )
                )
            )
        }
        val updated = appendSegment(
            base.copy(highlight = null, feedback = null),
            afterRaw,
            WakeEditFeedback(
                WakeEditKind.REPLACED,
                before = wrongClause.takeIf(String::isNotBlank),
                after = afterRaw
            )
        )
        return WakeTranscriptUpdate(updated)
    }

    private data class Replacement(
        val draft: WakeTranscriptDraft
    )

    private fun replaceLastOccurrence(
        draft: WakeTranscriptDraft,
        old: String,
        replacement: String
    ): Replacement? {
        if (draft.segments.isEmpty() || old.isNotEmpty().not()) return null
        for (index in draft.segments.indices.reversed()) {
            val segment = draft.segments[index]
            val at = segment.lastIndexOf(old, ignoreCase = true)
            if (at < 0) continue
            val updatedSegment = segment.substring(0, at) + replacement + segment.substring(at + old.length)
            val segments = draft.segments.toMutableList().also { it[index] = updatedSegment }
            val start = offsetOfSegment(segments, index) + at
            return Replacement(
                draft.copy(
                    segments = segments,
                    awaitingCorrection = false,
                    highlight = WakeTextHighlight(start, start + replacement.length),
                    feedback = WakeEditFeedback(
                        WakeEditKind.REPLACED,
                        before = old,
                        after = replacement
                    )
                )
            )
        }
        return null
    }

    private fun replaceLastClause(
        draft: WakeTranscriptDraft,
        replacement: String,
        reportedOld: String?
    ): Replacement {
        if (draft.segments.isEmpty()) {
            return Replacement(
                draft.copy(
                    segments = listOf(replacement),
                    awaitingCorrection = false,
                    highlight = WakeTextHighlight(0, replacement.length),
                    feedback = WakeEditFeedback(
                        WakeEditKind.REPLACED,
                        before = reportedOld?.takeIf(String::isNotBlank),
                        after = replacement
                    )
                )
            )
        }
        val (prefix, removed) = splitLastClause(draft.segments.last())
        val segments = buildList {
            addAll(draft.segments.dropLast(1))
            if (prefix.isNotBlank()) add(prefix)
            add(replacement)
        }
        val start = offsetOfSegment(segments, segments.lastIndex)
        return Replacement(
            draft.copy(
                segments = segments,
                awaitingCorrection = false,
                highlight = WakeTextHighlight(start, start + replacement.length),
                feedback = WakeEditFeedback(
                    WakeEditKind.REPLACED,
                    before = reportedOld?.takeIf(String::isNotBlank)
                        ?: removed.takeIf(String::isNotBlank),
                    after = replacement
                )
            )
        )
    }

    private fun removeLastClause(draft: WakeTranscriptDraft): WakeTranscriptDraft {
        if (draft.segments.isEmpty()) return draft
        val (prefix, _) = splitLastClause(draft.segments.last())
        val segments = buildList {
            addAll(draft.segments.dropLast(1))
            if (prefix.isNotBlank()) add(prefix)
        }
        return draft.copy(segments = segments, highlight = null)
    }

    private fun appendSegment(
        draft: WakeTranscriptDraft,
        text: String,
        feedback: WakeEditFeedback? = null
    ): WakeTranscriptDraft {
        val clean = text.trim()
        if (clean.isEmpty()) return draft
        val segments = draft.segments + clean
        val start = offsetOfSegment(segments, segments.lastIndex)
        return draft.copy(
            segments = segments,
            awaitingCorrection = false,
            highlight = if (feedback?.kind == WakeEditKind.REPLACED) {
                WakeTextHighlight(start, start + clean.length)
            } else null,
            feedback = feedback
        )
    }

    private fun offsetOfSegment(segments: List<String>, index: Int): Int {
        var offset = 0
        for (i in 0 until index) {
            offset += segments[i].length
            if (i < segments.lastIndex) offset += 1
        }
        return offset
    }

    private fun splitLastClause(text: String): Pair<String, String> {
        val trimmed = text.trim().trimEnd(*CLAUSE_SEPARATORS)
        if (trimmed.isEmpty()) return "" to ""
        var split = -1
        for (index in trimmed.indices.reversed()) {
            if (trimmed[index] in CLAUSE_SEPARATORS) {
                split = index
                break
            }
        }
        if (split < 0) return "" to trimmed.trim()
        val prefix = trimmed.substring(0, split).trim().trimEnd(*CLAUSE_SEPARATORS)
        val last = trimmed.substring(split + 1).trim()
        return if (last.isBlank()) "" to prefix else prefix to last
    }

    private fun lastClauseOfDraft(draft: WakeTranscriptDraft): String =
        draft.segments.lastOrNull()?.let { splitLastClause(it).second }.orEmpty()

    private fun cleanTarget(raw: String): String =
        raw.trim().trim('“', '”', '"', '\'', '‘', '’', '。', '，', ',', '.', '!', '！', '?', '？').trim()

    private fun stripTrailing(text: String): String =
        text.trim().trimEnd('。', '，', ',', '.', '!', '！', '?', '？', '；', ';', '、', ' ')

    private fun commandKey(text: String): String =
        stripTrailing(text).replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private val CLAUSE_SEPARATORS = charArrayOf('，', ',', '。', '；', ';', '！', '!', '？', '?', '\n')
    private const val MAX_DRAFT_CHARS = 2_000
}
