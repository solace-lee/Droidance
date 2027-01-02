// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.droidance.MainActivity
import com.droidance.R
import java.util.Calendar

/** Posts opt-in message alerts while honoring quiet hours and important contacts. */
class NotificationAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_NOTIFICATION_ALERT) return
        val settings = NotificationAlertSettingsStore.read(context)
        if (!settings.enabled) return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().trim()
        val content = intent.getStringExtra(EXTRA_CONTENT).orEmpty().trim()
        if (title.isBlank() && content.isBlank()) return
        val appName = intent.getStringExtra(EXTRA_APP).orEmpty().trim()
            .ifBlank { context.getString(R.string.notification_alert_unknown_app) }
        val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        val important = settings.isImportant("$title $content")
        val calendar = Calendar.getInstance()
        val minutes = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        if (!important && settings.isQuiet(minutes)) return

        val dedupe = context.getSharedPreferences("notification_alert_dedupe", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastAt = dedupe.getLong("last_at", 0L)
        if (now - lastAt < 3_500L) return
        if (dedupe.getString("last_key", "") == key &&
            dedupe.getString("last_title", "") == title &&
            dedupe.getString("last_content", "") == content &&
            now - lastAt < 300_000L
        ) return
        dedupe.edit()
            .putLong("last_at", now)
            .putString("last_key", key)
            .putString("last_title", title)
            .putString("last_content", content)
            .apply()
        postAlert(context, appName, title, content, important)
    }

    @SuppressLint("MissingPermission")
    private fun postAlert(
        context: Context,
        appName: String,
        title: String,
        content: String,
        important: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ALERTS,
            context.getString(R.string.notification_alert_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_alert_channel_description)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
        val open = PendingIntent.getActivity(
            context,
            9101,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_WORKBENCH, "notifications")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notificationTitle = context.getString(
            if (important) R.string.notification_alert_important
            else R.string.notification_alert_title,
            appName
        )
        val text = listOf(title, content)
            .filter(String::isNotBlank)
            .joinToString(" · ")
            .ifBlank { appName }
            .take(300)
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_live_mic)
            .setContentTitle(notificationTitle)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        runCatching { manager.notify(ALERT_NOTIFICATION_ID, notification) }
    }

    companion object {
        const val ACTION_NOTIFICATION_ALERT = "com.droidance.notifications.ALERT"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CONTENT = "content"
        const val EXTRA_APP = "app"
        const val EXTRA_KEY = "key"
        private const val CHANNEL_ALERTS = "notification_digest_alerts"
        private const val ALERT_NOTIFICATION_ID = 8043
    }
}
