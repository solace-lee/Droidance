// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.model.llm

import com.droidance.core.model.llm.session.ModelTransport

/** A Provider address is either an API root or a complete endpoint of either protocol. */
object ProviderEndpoint {
    fun resolve(baseUrl: String, transport: ModelTransport): String = apiRoot(baseUrl) + transport.path

    /**
     * Public API endpoints need an OS-validated internet path before a retry.
     * Loopback, private LAN, link-local and .local destinations stay reachable on a local-only network.
     */
    fun requiresValidatedInternet(baseUrl: String): Boolean = !isLocalDestination(baseUrl)

    fun resolveGeminiGenerateContent(baseUrl: String, model: String): String {
        val cleanModel = model.trim().removePrefix("models/")
        return "${apiRoot(baseUrl)}/models/$cleanModel:streamGenerateContent?alt=sse"
    }

    fun resolveGeminiInteractions(baseUrl: String): String = "${apiRoot(baseUrl)}/interactions"

    fun apiRoot(baseUrl: String): String {
        val trimmed = baseUrl.trim().removeSuffix(MiniSkydiveCache.OPT_IN).trimEnd('/')
        val suffix = KNOWN_SUFFIXES.firstOrNull { trimmed.endsWith(it) } ?: return trimmed
        return trimmed.removeSuffix(suffix)
    }

    private fun isLocalDestination(baseUrl: String): Boolean {
        val host = runCatching { java.net.URI(baseUrl.trim()).host }
            .getOrNull()?.trim('[', ']')?.lowercase()?.takeIf(String::isNotBlank) ?: return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        if (host == "::1") return true
        if (host.contains(':')) {
            return host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:")
        }
        val octets = host.split('.').mapNotNull(String::toIntOrNull)
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        val first = octets[0]
        val second = octets[1]
        return first == 10 || first == 127 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            (first == 100 && second in 64..127) ||
            (first == 169 && second == 254)
    }

    private val KNOWN_SUFFIXES = listOf(
        "/responses",
        "/chat/completions",
        "/interactions",
        "/messages"
    )

    private val ModelTransport.path: String
        get() = when (this) {
            ModelTransport.OPENAI_RESPONSES -> "/responses"
            ModelTransport.GENERIC_CHAT_COMPLETIONS -> "/chat/completions"
            ModelTransport.GEMINI_NATIVE -> "/interactions"
            ModelTransport.ANTHROPIC_MESSAGES -> "/messages"
        }
}
