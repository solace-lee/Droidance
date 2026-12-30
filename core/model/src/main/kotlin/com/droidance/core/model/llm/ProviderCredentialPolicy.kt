// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.model.llm

class InvalidProviderCredentialException : IllegalArgumentException(
    "Provider API key must be a single line of visible ASCII characters"
)

/** Bearer credentials cannot contain line breaks or control characters. */
object ProviderCredentialPolicy {
    /**
     * Pasting from a notes app can append a label on a later line. Keep the first non-empty
     * line only; it still goes through [isValid] before being used or saved.
     */
    fun normalize(raw: String): String = raw.removePrefix("\uFEFF")
        .lineSequence()
        .map(String::trim)
        .firstOrNull(String::isNotEmpty)
        .orEmpty()

    /** Printable ASCII excluding spaces matches the values OkHttp can place in auth headers. */
    fun isValid(value: String): Boolean = value.isNotEmpty() && value.all { it in '\u0021'..'\u007e' }

    fun requireValid(raw: String): String {
        val value = normalize(raw)
        if (value.isNotEmpty() && !isValid(value)) throw InvalidProviderCredentialException()
        return value
    }
}
