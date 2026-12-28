// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0
package com.droidance.voice.skydive

import android.view.KeyEvent
import com.droidance.DroidanceApp
import com.droidance.core.device.agent.device.ILiveDeviceSession
import com.droidance.core.device.agent.device.LiveActionChain
import com.droidance.settings.ExecutionSettingsRepository
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal fun verifySkydiveSource(
    source: String,
    foreground: String?,
    apps: List<com.droidance.core.device.config.AppInfo>
): JSONObject {
    val expected = matchingApps(source, apps).singleOrNull()
        ?.takeIf { it.label.equals(source, true) || it.packageName.equals(source, true) }
    return when {
        foreground.isNullOrBlank() -> SkydiveTools.failure("window_unavailable")
        foreground == source || foreground == expected?.packageName -> JSONObject().put("foreground", foreground)
        else -> SkydiveTools.failure("wrong_foreground")
            .put("expected_app", expected?.packageName ?: source).put("foreground", foreground)
    }
}

internal class SkydiveAndroidTools(
    private val app: DroidanceApp,
    private val device: ILiveDeviceSession,
    private val onOpening: (String) -> Unit,
    private val sync: () -> Boolean
) {
    private val settings = ExecutionSettingsRepository(app)

    suspend fun verifySource(source: String, frame: SkydiveFrame): JSONObject {
        val apps = app.installedAppsManager.getAllAwait()
        val foreground = device.foregroundPackage(frame.authorityEpoch)
        val state = device.state()
        if (!state.getBoolean("alive") || state.getBoolean("paused") || state.getBoolean("touching") ||
            state.getInt("authorityEpoch", -1) != frame.authorityEpoch ||
            state.getInt("inputWindow", -1) != frame.inputWindow
        ) return SkydiveTools.failure("stale_context")
        return verifySkydiveSource(source, foreground, apps)
    }

    suspend fun execute(name: String, args: JSONObject, frame: SkydiveFrame, current: () -> Boolean): JSONObject {
        val authority = frame.authorityEpoch
        val window = frame.inputWindow
        fun ready(): Boolean {
            if (!current()) return false
            val state = device.state()
            return current() && state.getBoolean("alive") && !state.getBoolean("paused") && !state.getBoolean("touching") &&
                state.getInt("authorityEpoch", -1) == authority && state.getInt("inputWindow", -1) == window
        }
        if (!ready()) return SkydiveTools.failure("stale_context")
        if (name == "inspect_window") {
            val includeControls = args.getString("detail") == "controls"
            val data = device.inspectWindow(includeControls, window, authority)
            val pkg = data.getString("package") ?: return SkydiveTools.failure("window_unavailable")
            val result = JSONObject().put("package", pkg).put("window_focused", data.getBoolean("window_focused"))
            if (data.containsKey("keyboard_visible")) result.put("keyboard_visible", data.getBoolean("keyboard_visible"))
            if (includeControls) {
                val controls = data.getString("controls") ?: return SkydiveTools.failure("controls_unavailable")
                result.put("controls", JSONArray(controls)).put("bounds_width", frame.deviceWidth).put("bounds_height", frame.deviceHeight)
            }
            return result
        }
        val response = JSONObject()
        val target = when (name) {
            "find_app", "open_app", "open_deeplink" -> {
                val query = args.getString(if (name == "find_app") "query" else "app").trim()
                val apps = matchingApps(query, app.installedAppsManager.getAllAwait())
                val exact = apps.singleOrNull()?.takeIf { it.label.trim().equals(query, true) || it.packageName.equals(query, true) }
                if (name == "find_app" || exact == null) {
                    val routes = if (settings.isDeepLinkEnabled()) app.deepLinkKnowledgeStore.allRoutes() else emptyList()
                    val matches = JSONArray()
                    for (candidate in apps.take(6)) {
                        val actions = routes.filter { it.packageName == candidate.packageName }.map { it.action }.distinct().take(12)
                        matches.put(JSONObject().put("label", candidate.label.take(120)).put("package", candidate.packageName)
                            .put("actions", JSONArray(actions)))
                    }
                    if (apps.isEmpty()) return SkydiveTools.failure("app_not_found")
                    if (name != "find_app") response.put("error", "exact_target_required")
                    return response.put("matches", matches)
                }
                exact
            }
            else -> null
        }
        if (!ready()) return SkydiveTools.failure("interrupted")
        val dispatched = when (name) {
            "system_navigation" -> {
                val key = when (args.getString("action")) {
                    "home" -> KeyEvent.KEYCODE_HOME
                    "back" -> KeyEvent.KEYCODE_BACK
                    "recents" -> KeyEvent.KEYCODE_APP_SWITCH
                    "search" -> KeyEvent.KEYCODE_SEARCH
                    else -> return SkydiveTools.failure("unsupported_navigation")
                }
                device.pressKey(key, window, authority, LiveActionChain.CONT_NONE)
            }
            "replace_text" -> device.replaceFocusedText(args.getString("text"), window, authority)
            "open_app", "open_deeplink" -> {
                val appInfo = requireNotNull(target)
                if (name == "open_deeplink" && !settings.isDeepLinkEnabled()) return SkydiveTools.failure("deeplink_disabled")
                if (name == "open_app" && device.foregroundPackage(authority) == appInfo.packageName) {
                    return response.put("foreground", appInfo.packageName).put("already_open", true)
                }
                if (!current()) return SkydiveTools.failure("interrupted")
                onOpening(appInfo.label)
                device.launchApp(appInfo.packageName, args.optString("action"), args.optString("keyword"), window, authority)
            }
            else -> return SkydiveTools.failure("unsupported_tool")
        }
        if (!dispatched) return SkydiveTools.failure("device_rejected")
        response.put("dispatched", true)
        if (!sync() || !current()) return response.put("error", "interrupted")
        if (target != null) {
            for (attempt in 0..8) {
                if (!current()) return response.put("error", "interrupted")
                val foreground = device.foregroundPackage(authority)
                response.put("foreground", foreground ?: JSONObject.NULL)
                if (foreground == target.packageName) return response.put("page_verified", false)
                if (attempt < 8) delay(125L)
            }
            response.put("error", "foreground_unconfirmed")
        }
        return response
    }
}
