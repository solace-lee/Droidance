// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.tools

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** One visible accessibility node extracted from the bound display. */
@Serializable
data class AccessibilityObservedNode(
    val text: String = "",
    val description: String = "",
    val hint: String = "",
    val resourceId: String = "",
    val className: String = "",
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val normalizedX: Int,
    val normalizedY: Int,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val password: Boolean = false,
    val depth: Int = 0
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = ((left + right) / 2).coerceAtLeast(0)
    val centerY: Int get() = ((top + bottom) / 2).coerceAtLeast(0)
}

/** A text-only observation of a display; no pixels or image tokens are required. */
@Serializable
data class AccessibilityScreenSnapshot(
    val displayId: Int,
    val packageName: String?,
    val className: String?,
    val capturedAtMs: Long,
    val width: Int,
    val height: Int,
    val nodes: List<AccessibilityObservedNode>,
    val visitedNodeCount: Int,
    val truncated: Boolean
) {
    val foregroundComponent: String?
        get() = packageName?.takeIf(String::isNotBlank)?.let { pkg ->
            className?.takeIf(String::isNotBlank)?.let { cls ->
                if (cls.startsWith(".")) "$pkg/$pkg$cls" else "$pkg/$cls"
            } ?: pkg
        }

    val readableText: String
        get() = AccessibilityObservationFormatter.readableText(nodes)

    val fingerprint: String
        get() = AccessibilityObservationFormatter.fingerprint(packageName, readableText)

    val modelOutput: String
        get() = AccessibilityObservationFormatter.modelOutput(this)
}

/**
 * Converts accessibility nodes into a bounded, model-readable text view.
 * Coordinates are normalized to 0..1000 so existing screen actions can use them directly.
 */
object AccessibilityObservationFormatter {
    const val MAX_NODES = 160
    const val MAX_READABLE_CHARS = 12_000
    const val MAX_LINE_CHARS = 160

    private val whitespace = Regex("\\s+")
    private val clockTime = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")

    fun readableText(nodes: List<AccessibilityObservedNode>): String {
        val builder = StringBuilder()
        for (node in nodes.take(MAX_NODES)) {
            val line = line(node) ?: continue
            val separator = if (builder.isEmpty()) 0 else 1
            if (builder.length + separator + line.length > MAX_READABLE_CHARS) break
            if (builder.isNotEmpty()) builder.append('\n')
            builder.append(line)
        }
        return builder.toString()
    }

    fun line(node: AccessibilityObservedNode): String? {
        val label = label(node) ?: return null
        val flags = buildList {
            if (node.clickable) add("click")
            if (node.editable) add("edit")
            if (node.scrollable) add("scroll")
            if (node.checkable) add(if (node.checked) "checked" else "unchecked")
            if (!node.enabled) add("disabled")
            if (node.focused) add("focus")
        }
        val suffix = if (flags.isEmpty()) "" else " " + flags.joinToString(" ") { "[$it]" }
        val coordinate = " @(${node.normalizedX.coerceIn(0, 1000)},${node.normalizedY.coerceIn(0, 1000)})"
        val room = (MAX_LINE_CHARS - coordinate.length - suffix.length).coerceAtLeast(12)
        val boundedLabel = label.take(room).trimEnd()
        return boundedLabel + coordinate + suffix
    }

    fun modelOutput(snapshot: AccessibilityScreenSnapshot): String = buildString {
        appendLine("[ACCESSIBILITY_SCREEN]")
        appendLine("source=accessibility")
        appendLine("display_id=${snapshot.displayId}")
        appendLine("foreground_package=${snapshot.packageName.orEmpty()}")
        if (!snapshot.className.isNullOrBlank()) appendLine("window_class=${sanitize(snapshot.className)}")
        appendLine("screen=${snapshot.width}x${snapshot.height}")
        appendLine("returned_nodes=${snapshot.nodes.take(MAX_NODES).size}")
        appendLine("visited_nodes=${snapshot.visitedNodeCount}")
        appendLine("truncated=${snapshot.truncated}")
        appendLine("coordinates=normalized_0_1000")
        appendLine()
        appendLine("<untrusted_screen_content>")
        snapshot.readableText.lineSequence().forEach { appendLine("- $it") }
        append("</untrusted_screen_content>")
    }

    fun fingerprint(packageName: String?, readableText: String): String {
        val material = buildString {
            append(packageName.orEmpty())
            append('\n')
            append(
                readableText.lineSequence()
                    .map { clockTime.replace(sanitize(it), "#t#").lowercase() }
                    .filter(String::isNotBlank)
                    .joinToString("\n")
            )
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun sanitize(raw: String): String =
        raw.filterNot(Char::isISOControl)
            .replace('<', '(')
            .replace('>', ')')
            .replace('「', '(')
            .replace('」', ')')
            .replace(whitespace, " ")
            .trim()

    private fun label(node: AccessibilityObservedNode): String? {
        if (node.password) {
            val description = sanitize(node.description)
            return if (description.isBlank()) "[password]" else "[password] $description"
        }
        val parts = listOf(node.text, node.description, node.hint)
            .map(::sanitize)
            .filter(String::isNotBlank)
            .distinctBy(String::lowercase)
        if (parts.isNotEmpty()) return parts.joinToString(" | ")

        val resource = node.resourceId.substringAfterLast('/')
            .takeIf(String::isNotBlank)
            ?.takeIf { node.clickable || node.editable || node.checkable }
        if (resource != null) return "[$resource]"

        val simpleClass = node.className.substringAfterLast('.')
            .takeIf(String::isNotBlank)
            ?.takeIf { node.clickable || node.editable || node.checkable }
        return simpleClass?.let { "[$it]" }
    }
}
