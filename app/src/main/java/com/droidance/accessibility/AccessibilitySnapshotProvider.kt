// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.accessibility

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.droidance.agent.device.DroidanceAccessibilityService
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Bounded bridge from the resident shell-owned runtime to the app-process AccessibilityService.
 * The provider is protected by android.permission.DUMP and accepts only shell/root/self callers.
 */
class AccessibilitySnapshotProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val callerUid = Binder.getCallingUid()
        if (callerUid != ROOT_UID && callerUid != SHELL_UID && callerUid != Process.myUid()) {
            throw SecurityException("Accessibility snapshot caller is not allowed")
        }
        val appContext = context ?: throw IllegalStateException("Provider context unavailable")
        val enabled = DroidanceAccessibilityService.isEnabled(appContext)
        if (method == METHOD_STATUS) {
            return Bundle().apply {
                putBoolean(KEY_ENABLED, enabled)
                putBoolean(KEY_SERVICE_BOUND, DroidanceAccessibilityService.activeService() != null)
            }
        }
        if (method != METHOD_CAPTURE) {
            return Bundle().apply { putString(KEY_ERROR, "unsupported_method") }
        }
        val displayId = extras?.getInt(KEY_DISPLAY_ID, 0) ?: 0
        val width = extras?.getInt(KEY_WIDTH, 0) ?: 0
        val height = extras?.getInt(KEY_HEIGHT, 0) ?: 0
        val service = DroidanceAccessibilityService.activeService()
        val snapshot = if (enabled && service != null && width > 0 && height > 0) {
            runCatching {
                service.captureScreenSnapshot(
                    displayId = displayId,
                    width = width,
                    height = height
                )
            }.getOrNull()
        } else null
        return Bundle().apply {
            putBoolean(KEY_ENABLED, enabled)
            putBoolean(KEY_SERVICE_BOUND, service != null)
            if (snapshot != null) putString(KEY_SNAPSHOT, Json.encodeToString(snapshot))
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val METHOD_STATUS = "status"
        const val METHOD_CAPTURE = "capture"
        const val KEY_ENABLED = "enabled"
        const val KEY_SERVICE_BOUND = "service_bound"
        const val KEY_SNAPSHOT = "snapshot"
        const val KEY_ERROR = "error"
        const val KEY_DISPLAY_ID = "display_id"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"

        private const val ROOT_UID = 0
        private const val SHELL_UID = 2000
    }
}
