// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.notifications

import android.content.Context
import java.util.Locale

data class NotificationAlertSettings(
    val enabled: Boolean = false,
    val quietHoursEnabled: Boolean = true,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val importantContacts: List<String> = emptyList()
) {
    fun isQuiet(minutesOfDay: Int): Boolean {
        if (!quietHoursEnabled) return false
        val start = quietStartMinutes.coerceIn(0, MINUTES_PER_DAY - 1)
        val end = quietEndMinutes.coerceIn(0, MINUTES_PER_DAY - 1)
        if (start == end) return false
        val minute = minutesOfDay.coerceIn(0, MINUTES_PER_DAY - 1)
        return if (start < end) minute in start until end
        else minute >= start || minute < end
    }

    fun isImportant(text: String): Boolean {
        if (text.isBlank()) return false
        return importantContacts.any { contact ->
            contact.isNotBlank() && text.contains(contact, ignoreCase = true)
        }
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
    }
}

object NotificationAlertSettingsStore {
    private const val PREFS = "notification_alerts"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_QUIET_ENABLED = "quiet_enabled"
    private const val KEY_QUIET_START = "quiet_start"
    private const val KEY_QUIET_END = "quiet_end"
    private const val KEY_IMPORTANT = "important_contacts"

    fun read(context: Context): NotificationAlertSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return NotificationAlertSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            quietHoursEnabled = prefs.getBoolean(KEY_QUIET_ENABLED, true),
            quietStartMinutes = prefs.getInt(KEY_QUIET_START, 22 * 60)
                .coerceIn(0, NotificationAlertSettings.MINUTES_PER_DAY - 1),
            quietEndMinutes = prefs.getInt(KEY_QUIET_END, 7 * 60)
                .coerceIn(0, NotificationAlertSettings.MINUTES_PER_DAY - 1),
            importantContacts = prefs.getString(KEY_IMPORTANT, null)
                ?.lineSequence()
                ?.map(String::trim)
                ?.filter(String::isNotBlank)
                ?.distinct()
                ?.take(50)
                ?.toList()
                .orEmpty()
        )
    }

    fun save(context: Context, settings: NotificationAlertSettings) {
        val normalized = settings.copy(
            quietStartMinutes = settings.quietStartMinutes
                .coerceIn(0, NotificationAlertSettings.MINUTES_PER_DAY - 1),
            quietEndMinutes = settings.quietEndMinutes
                .coerceIn(0, NotificationAlertSettings.MINUTES_PER_DAY - 1),
            importantContacts = settings.importantContacts
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
                .take(50)
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putBoolean(KEY_QUIET_ENABLED, normalized.quietHoursEnabled)
            .putInt(KEY_QUIET_START, normalized.quietStartMinutes)
            .putInt(KEY_QUIET_END, normalized.quietEndMinutes)
            .putString(KEY_IMPORTANT, normalized.importantContacts.joinToString("\n"))
            .apply()
    }
}

internal fun formatMinutesOfDay(minutes: Int): String {
    val normalized = minutes.coerceIn(0, NotificationAlertSettings.MINUTES_PER_DAY - 1)
    return String.format(Locale.US, "%02d:%02d", normalized / 60, normalized % 60)
}
