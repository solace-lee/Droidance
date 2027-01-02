// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import com.droidance.R

data class WakeWordSettings(
    val enabled: Boolean = false,
    val phrase: String,
    val sensitivity: Float = DEFAULT_SENSITIVITY,
    val soundFeedback: Boolean = true,
    val hapticFeedback: Boolean = true,
    val captionsEnabled: Boolean = true,
    val sendMode: WakeSendMode = WakeSendMode.CONFIRM,
    val extraPhrases: List<String> = emptyList(),
    val continuousConversation: Boolean = true
) {
    fun normalized(): WakeWordSettings = copy(
        phrase = normalizePhrase(phrase),
        sensitivity = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    )

    val threshold: Float
        get() = (0.40f - normalized().sensitivity * 0.30f).coerceIn(0.10f, 0.40f)

    val allPhrases: List<String>
        get() = (listOf(phrase) + extraPhrases)
            .map(::normalizePhrase)
            .filter(String::isNotBlank)
            .distinct()
            .take(MAX_WAKE_PHRASES)

    companion object {
        const val MIN_SENSITIVITY = 0.1f
        const val MAX_SENSITIVITY = 0.9f
        const val DEFAULT_SENSITIVITY = 0.5f
        const val MAX_CHARS = 24
        const val MAX_WAKE_PHRASES = 3

        fun normalizePhrase(value: String): String =
            value.trim().replace(Regex("\\s+"), " ").take(MAX_CHARS)

        fun default(context: Context): WakeWordSettings = WakeWordSettings(
            phrase = context.getString(R.string.wake_word_default_phrase)
        )
    }
}

enum class WakeSendMode(val wireName: String) {
    AUTO("auto"),
    CONFIRM("confirm"),
    MANUAL("manual");

    companion object {
        fun parse(value: String?): WakeSendMode =
            entries.firstOrNull { it.wireName == value } ?: CONFIRM
    }
}

object WakeWordSettingsStore {
    private const val PREFS = "wake_word"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PHRASE = "phrase"
    private const val KEY_SENSITIVITY = "sensitivity"
    private const val KEY_SOUND = "sound_feedback"
    private const val KEY_HAPTIC = "haptic_feedback"
    private const val KEY_CAPTIONS = "captions"
    private const val KEY_SEND_MODE = "send_mode"
    private const val KEY_EXTRA_PHRASES = "extra_phrases"
    private const val KEY_CONTINUOUS = "continuous_conversation"

    fun read(context: Context): WakeWordSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WakeWordSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            phrase = prefs.getString(KEY_PHRASE, null)
                ?: context.getString(R.string.wake_word_default_phrase),
            sensitivity = prefs.getFloat(
                KEY_SENSITIVITY,
                WakeWordSettings.DEFAULT_SENSITIVITY
            ),
            soundFeedback = prefs.getBoolean(KEY_SOUND, true),
            hapticFeedback = prefs.getBoolean(KEY_HAPTIC, true),
            captionsEnabled = prefs.getBoolean(KEY_CAPTIONS, true),
            sendMode = WakeSendMode.parse(prefs.getString(KEY_SEND_MODE, null)),
            extraPhrases = prefs.getString(KEY_EXTRA_PHRASES, null)
                ?.lineSequence()
                ?.map(WakeWordSettings::normalizePhrase)
                ?.filter(String::isNotBlank)
                ?.distinct()
                ?.take(WakeWordSettings.MAX_WAKE_PHRASES - 1)
                ?.toList()
                .orEmpty(),
            continuousConversation = prefs.getBoolean(KEY_CONTINUOUS, true)
        ).normalized()
    }

    fun save(context: Context, settings: WakeWordSettings) {
        val normalized = settings.normalized()
        check(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, normalized.enabled)
                .putString(KEY_PHRASE, normalized.phrase)
                .putFloat(KEY_SENSITIVITY, normalized.sensitivity)
                .putBoolean(KEY_SOUND, normalized.soundFeedback)
                .putBoolean(KEY_HAPTIC, normalized.hapticFeedback)
                .putBoolean(KEY_CAPTIONS, normalized.captionsEnabled)
                .putString(KEY_SEND_MODE, normalized.sendMode.wireName)
                .putString(
                    KEY_EXTRA_PHRASES,
                    normalized.allPhrases.drop(1).joinToString("\n")
                )
                .putBoolean(KEY_CONTINUOUS, normalized.continuousConversation)
                .commit()
        ) { "Wake word settings could not be saved" }
    }
}
