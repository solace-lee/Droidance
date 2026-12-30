// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent.device

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import com.droidance.accessibility.AccessibilitySnapshotProvider
import com.droidance.core.agent.device.ExecutionContext
import com.droidance.core.agent.tools.AccessibilityScreenSnapshot
import com.droidance.core.device.agent.device.RuntimeContentProviders
import com.droidance.core.device.agent.device.RuntimeProcessRole
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Accessibility-first observation source shared by the app process and the resident shell runtime.
 *
 * The AccessibilityService lives in the app process while task execution runs in the shell-owned
 * runtime process. Capture therefore uses the in-process service when present and otherwise calls
 * the DUMP-protected snapshot provider. Every failure returns null so callers fall back to the
 * original screenshot pipeline.
 */
@Singleton
class AccessibilityScreenReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val displaySnapshotResolver: DisplaySnapshotResolver
) {
    private val authority = "${context.applicationInfo.packageName}.accessibility"
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedEnabled: Boolean? = null

    @Volatile
    private var cachedEnabledAtMs: Long = 0L

    fun isEnabled(): Boolean {
        if (DroidanceAccessibilityService.activeService() != null) {
            updateEnabledCache(true)
            return true
        }
        val now = SystemClock.elapsedRealtime()
        val cached = cachedEnabled
        if (cached != null && now - cachedEnabledAtMs in 0..STATUS_CACHE_MS) return cached
        val enabled = queryRemoteStatus() ?: runCatching {
            DroidanceAccessibilityService.isEnabled(context)
        }.getOrDefault(false)
        updateEnabledCache(enabled)
        return enabled
    }

    fun isReady(): Boolean = isEnabled()

    suspend fun capture(
        execution: ExecutionContext,
        expectedPackage: String? = null
    ): AccessibilityScreenSnapshot? {
        if (!isEnabled()) return null
        return captureCurrent(execution)
    }

    suspend fun captureSettled(
        execution: ExecutionContext,
        expectedPackage: String? = null,
        timeoutMs: Long = 360L,
        pollMs: Long = 45L
    ): AccessibilityScreenSnapshot? {
        if (!isEnabled()) return null
        val deadline = SystemClock.elapsedRealtime() + timeoutMs.coerceIn(0L, 1_000L)
        var previousFingerprint: String? = null
        var latest: AccessibilityScreenSnapshot? = null
        while (true) {
            val candidate = captureCurrent(execution)
            if (candidate != null) {
                latest = candidate
                if (previousFingerprint == candidate.fingerprint) return candidate
                previousFingerprint = candidate.fingerprint
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0L) break
            delay(minOf(pollMs.coerceAtLeast(15L), remaining))
        }
        return latest
    }

    private suspend fun captureCurrent(execution: ExecutionContext): AccessibilityScreenSnapshot? {
        val local = DroidanceAccessibilityService.activeService()
        return if (local != null) {
            captureWithLocal(local, execution)
        } else {
            captureRemote(execution)
        }
    }

    private suspend fun captureWithLocal(
        service: DroidanceAccessibilityService,
        execution: ExecutionContext
    ): AccessibilityScreenSnapshot? {
        val display = runCatching { displaySnapshotResolver.capture(execution.displayId) }.getOrNull()
            ?: return null
        if (display.width <= 0 || display.height <= 0) return null
        return withContext(Dispatchers.IO) {
            runInterruptible {
                runCatching {
                    service.captureScreenSnapshot(
                        displayId = execution.displayId,
                        width = display.width,
                        height = display.height
                    )
                }.getOrNull()
            }
        }
    }

    private suspend fun captureRemote(execution: ExecutionContext): AccessibilityScreenSnapshot? {
        val display = runCatching { displaySnapshotResolver.capture(execution.displayId) }.getOrNull()
            ?: return null
        if (display.width <= 0 || display.height <= 0) return null
        val extras = Bundle().apply {
            putInt(AccessibilitySnapshotProvider.KEY_DISPLAY_ID, execution.displayId)
            putInt(AccessibilitySnapshotProvider.KEY_WIDTH, display.width)
            putInt(AccessibilitySnapshotProvider.KEY_HEIGHT, display.height)
        }
        val reply = withContext(Dispatchers.IO) {
            runInterruptible {
                callProvider(AccessibilitySnapshotProvider.METHOD_CAPTURE, extras)
            }
        } ?: return null
        if (reply.containsKey(AccessibilitySnapshotProvider.KEY_ENABLED)) {
            updateEnabledCache(reply.getBoolean(AccessibilitySnapshotProvider.KEY_ENABLED, false))
        }
        val encoded = reply.getString(AccessibilitySnapshotProvider.KEY_SNAPSHOT) ?: return null
        return runCatching {
            json.decodeFromString<AccessibilityScreenSnapshot>(encoded)
        }.getOrNull()
    }

    private fun queryRemoteStatus(): Boolean? {
        val reply = callProvider(AccessibilitySnapshotProvider.METHOD_STATUS, null) ?: return null
        if (!reply.containsKey(AccessibilitySnapshotProvider.KEY_ENABLED)) return null
        return reply.getBoolean(AccessibilitySnapshotProvider.KEY_ENABLED, false)
    }

    private fun callProvider(method: String, extras: Bundle?): Bundle? {
        if (RuntimeProcessRole.isOwner) {
            runCatching { RuntimeContentProviders.acquire(authority) }
        }
        return runCatching {
            context.contentResolver.call(
                Uri.parse("content://$authority"),
                method,
                null,
                extras
            )
        }.getOrNull()
    }

    private fun updateEnabledCache(enabled: Boolean) {
        cachedEnabled = enabled
        cachedEnabledAtMs = SystemClock.elapsedRealtime()
    }

    private companion object {
        const val STATUS_CACHE_MS = 750L
    }
}
