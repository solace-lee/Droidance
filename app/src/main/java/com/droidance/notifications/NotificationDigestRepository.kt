// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.notifications

import android.content.Context
import android.os.Bundle
import com.droidance.automation.NotificationInfo
import com.droidance.runtime.RuntimeProcessClient
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class NotificationDigestSnapshot(
    val available: Boolean,
    val items: List<NotificationInfo>,
    val loadFailed: Boolean = false
)

@Singleton
class NotificationDigestRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): NotificationDigestSnapshot = withContext(Dispatchers.IO) {
        runCatching {
            val response = runtimeClient.get().command("notifications")
            val available = response.getBoolean("available")
            val items = json.decodeFromString<List<NotificationInfo>>(
                response.getString("items") ?: "[]"
            ).filter { it.packageName != context.packageName }
                .filter { it.title.isNotBlank() || it.content.isNotBlank() }
            NotificationDigestSnapshot(available = available, items = items)
        }.getOrElse {
            NotificationDigestSnapshot(available = false, items = emptyList(), loadFailed = true)
        }
    }

    suspend fun reply(key: String, text: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            runtimeClient.get().command("notificationReply", Bundle().apply {
                putString("key", key)
                putString("text", text)
            }).getBoolean("result")
        }.getOrDefault(false)
    }

    suspend fun open(key: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            runtimeClient.get().command("notificationClick", Bundle().apply {
                putString("key", key)
            }).getBoolean("result")
        }.getOrDefault(false)
    }
}
