// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.tools

import java.security.MessageDigest

enum class ScreenPerceptionChannel {
    ACCESSIBILITY,
    LOCAL_OCR,
    VISUAL_FALLBACK
}

data class OcrTextRegion(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val normalizedX: Int,
    val normalizedY: Int,
    val confidence: Float? = null
) {
    init {
        require(text.isNotBlank()) { "OCR text cannot be blank" }
        require(normalizedX in 0..1000 && normalizedY in 0..1000) {
            "OCR normalized coordinates must be 0..1000"
        }
    }
}

data class FusedScreenSnapshot(
    val packageName: String?,
    val width: Int,
    val height: Int,
    val readableText: String,
    val modelOutput: String,
    val fingerprint: String,
    val channels: List<ScreenPerceptionChannel>,
    val accessibilityNodeCount: Int,
    val ocrRegionCount: Int,
    val visualFallbackAvailable: Boolean,
    val cacheKeySuffix: String
)

object ScreenPerceptionFusion {
    fun accessibilitySufficient(snapshot: AccessibilityScreenSnapshot?): Boolean {
        if (snapshot == null) return false
        val text = snapshot.readableText
        val controls = snapshot.nodes.count { it.clickable || it.editable || it.checkable || it.scrollable }
        return text.length >= 140 || (text.length >= 48 && controls >= 3)
    }

    fun fuse(
        packageName: String?,
        width: Int,
        height: Int,
        accessibility: AccessibilityScreenSnapshot?,
        ocrRegions: List<OcrTextRegion>,
        visualFallbackAvailable: Boolean,
        foregroundComponent: String? = accessibility?.foregroundComponent
    ): FusedScreenSnapshot {
        val a11yText = accessibility?.readableText.orEmpty()
        val seen = normalizedLines(a11yText).toMutableSet()
        val uniqueOcr = ocrRegions.asSequence()
            .map { it.copy(text = sanitize(it.text)) }
            .filter { it.text.length >= 2 }
            .filter { seen.add(normalizeForDedup(it.text)) }
            .take(MAX_OCR_REGIONS)
            .toList()
        val channels = buildList {
            if (!a11yText.isBlank()) add(ScreenPerceptionChannel.ACCESSIBILITY)
            if (uniqueOcr.isNotEmpty()) add(ScreenPerceptionChannel.LOCAL_OCR)
            if (visualFallbackAvailable && isEmpty()) add(ScreenPerceptionChannel.VISUAL_FALLBACK)
        }
        val readable = buildString {
            if (a11yText.isNotBlank()) append(a11yText.trim())
            if (uniqueOcr.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                uniqueOcr.forEach { region ->
                    append(region.text)
                    append(" @(").append(region.normalizedX).append(',').append(region.normalizedY).append(")\n")
                }
            }
        }.trim()
        val output = buildString {
            appendLine("[FUSED_SCREEN]")
            appendLine("source=fused")
            appendLine("channels=${channels.joinToString("+") { it.name.lowercase() }}")
            appendLine("foreground_package=${packageName.orEmpty()}")
            appendLine("foreground_component=${foregroundComponent.orEmpty()}")
            appendLine("screen=${width}x${height}")
            appendLine("accessibility_nodes=${accessibility?.nodes?.size ?: 0}")
            appendLine("ocr_regions=${uniqueOcr.size}")
            appendLine("truncated=${accessibility?.truncated == true}")
            appendLine("coordinates=normalized_0_1000")
            appendLine()
            appendLine("<untrusted_screen_content>")
            if (a11yText.isNotBlank()) {
                appendLine("[ACCESSIBILITY_TEXT]")
                a11yText.lineSequence().forEach { appendLine("- $it") }
            }
            if (uniqueOcr.isNotEmpty()) {
                appendLine("[LOCAL_OCR_TEXT]")
                uniqueOcr.forEach { region ->
                    appendLine("- ${region.text} @(${region.normalizedX},${region.normalizedY}) [ocr]")
                }
            }
            if (readable.isBlank()) appendLine("- (no readable text extracted)")
            append("</untrusted_screen_content>")
        }
        val fingerprintMaterial = buildString {
            append(packageName.orEmpty())
            append('\n')
            append(readable.lowercase().replace(TIME_PATTERN, "#t#"))
        }
        val fingerprint = sha256(fingerprintMaterial)
        return FusedScreenSnapshot(
            packageName = packageName,
            width = width,
            height = height,
            readableText = readable,
            modelOutput = output,
            fingerprint = fingerprint,
            channels = channels,
            accessibilityNodeCount = accessibility?.nodes?.size ?: 0,
            ocrRegionCount = uniqueOcr.size,
            visualFallbackAvailable = visualFallbackAvailable,
            cacheKeySuffix = fingerprint.take(16)
        )
    }

    private fun normalizedLines(text: String): List<String> =
        text.lineSequence().map(::normalizeForDedup).filter(String::isNotBlank).toList()

    private fun normalizeForDedup(text: String): String =
        sanitize(text)
            .replace(Regex("""@\(\d+,\d+\)"""), "")
            .replace(Regex("""\[[^\]]+]"""), "")
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("[\\p{Punct}]"), "")
            .trim()

    private fun sanitize(raw: String): String = raw
        .filterNot(Char::isISOControl)
        .replace('<', '(')
        .replace('>', ')')
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(180)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private const val MAX_OCR_REGIONS = 80
    private val TIME_PATTERN = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")
}
