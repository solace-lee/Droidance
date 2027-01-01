// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import kotlin.math.min
import kotlin.math.roundToInt

/** Main-thread overlay window used only while a wake-word command session is active. */
internal class WakeWordOverlayWindow(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager: WindowManager? = appContext.getSystemService(WindowManager::class.java)
    private val density = appContext.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private var view: WakeWordOverlayView? = null
    private var params: WindowManager.LayoutParams? = null
    private var editing = false

    fun show(state: WakeWordUiState, actions: WakeWordActions): Boolean {
        if (!Settings.canDrawOverlays(appContext)) return false
        val manager = windowManager ?: return false
        view?.let { existing ->
            existing.actions = actions
            existing.bind(state)
            return true
        }
        val overlay = WakeWordOverlayView(appContext).apply {
            this.actions = actions
            onEditModeChanged = { edit ->
                editing = edit
                applyFocus(edit)
            }
        }
        val layoutParams = WindowManager.LayoutParams(
            min(screenWidth() - dp(24), dp(420)).coerceAtLeast(dp(240)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags() or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeight() + dp(10)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            title = "DroidanceWakeWord"
        }
        return try {
            manager.addView(overlay, layoutParams)
            view = overlay
            params = layoutParams
            editing = false
            overlay.bind(state)
            true
        } catch (_: Throwable) {
            runCatching { manager.removeView(overlay) }
            view = null
            params = null
            false
        }
    }

    fun update(state: WakeWordUiState) {
        view?.bind(state)
    }

    fun hide() {
        val current = view ?: return
        val manager = windowManager ?: return
        if (editing) {
            current.clearEditorFocus()
            appContext.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(current.windowToken, 0)
        }
        editing = false
        view = null
        params = null
        runCatching { manager.removeView(current) }
    }

    private fun applyFocus(focused: Boolean) {
        val current = view ?: return
        val manager = windowManager ?: return
        val currentParams = params ?: return
        currentParams.flags = if (focused) baseFlags() else baseFlags() or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        currentParams.softInputMode = if (focused) {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        if (!focused) {
            appContext.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(current.windowToken, 0)
        }
        runCatching { manager.updateViewLayout(current, currentParams) }
        if (focused) current.post { current.focusEditor() }
    }

    private fun baseFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_SECURE

    private fun screenWidth(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager?.currentWindowMetrics?.bounds?.width()
                ?: appContext.resources.displayMetrics.widthPixels
        } else {
            @Suppress("DEPRECATION")
            appContext.resources.displayMetrics.widthPixels
        }

    private fun statusBarHeight(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top
            }.getOrNull()?.let { if (it > 0) return it }
        }
        val resourceId = appContext.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resourceId > 0) appContext.resources.getDimensionPixelSize(resourceId) else dp(28)
    }
}
