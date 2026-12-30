// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0
package com.droidance.voice.skydive

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.droidance.DroidanceApp
import com.droidance.R
import com.droidance.core.device.config.AppInfo
import com.droidance.core.device.config.AppNameMatcher
import com.droidance.voice.LiveService
import kotlinx.coroutines.*

internal fun matchingApps(query: String, apps: List<AppInfo>): List<AppInfo> {
    val enabled = apps.filter { it.enabled != false && it.launcherVerified && !it.launchTarget.isNullOrBlank() }
    val exact = AppNameMatcher.findCandidates(query, enabled)
    return exact.ifEmpty {
        enabled.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
            .distinctBy { it.packageName }.sortedBy { it.label }
    }
}

/** Local, user-visible launcher for desktop search shortcuts. No caller-supplied launch target. */
class SkydiveAppSearchActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LiveService.running.value) { finish(); return }
        val search = EditText(this).apply {
            setHint(R.string.skydive_find_app)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val list = ListView(this)
        val empty = TextView(this)
        val padding = (resources.displayMetrics.density * 20).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(padding, padding * 4, padding, padding)
            addView(search)
            addView(empty)
            addView(list)
        })
        list.emptyView = empty
        val rows = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        list.adapter = rows
        var apps = emptyList<AppInfo>()
        var matches = emptyList<AppInfo>()
        fun filter() {
            val q = search.text.toString().trim()
            empty.text = if (q.isEmpty()) "" else getString(R.string.skydive_no_apps)
            matches = if (q.isEmpty()) emptyList() else matchingApps(q, apps).take(12)
            rows.clear()
            rows.addAll(matches.map { it.label + "\n" + it.packageName })
        }
        fun open(app: AppInfo) {
            if (!LiveService.running.value) { finish(); return }
            val target = packageManager.getLaunchIntentForPackage(app.packageName)
            if (target == null || runCatching { startActivity(target) }.isFailure) {
                search.error = getString(R.string.skydive_cannot_open)
            } else finish()
        }
        search.doAfterTextChanged { filter() }
        list.setOnItemClickListener { _, _, i, _ -> matches.getOrNull(i)?.let { open(it) } }
        search.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                matches.singleOrNull()?.let { open(it) }
                true
            } else false
        }
        search.requestFocus()
        scope.launch {
            apps = withContext(Dispatchers.IO) {
                (application as DroidanceApp).installedAppsManager.getAllAwait()
            }
            filter()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
