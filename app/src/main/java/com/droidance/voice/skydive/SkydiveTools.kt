// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0
package com.droidance.voice.skydive

import org.json.JSONArray
import org.json.JSONObject

/** The session only exposes typed operations. No arbitrary Intent, shell, or tool registry access. */
internal object SkydiveTools {
    private data class Spec(val description: String, val fields: Map<String, String>)
    // Skydive rejects the entire session when more than eight tools are declared.
    private val specs = mapOf(
        "find_app" to Spec("Find matching launchable Android apps and available catalog actions.", mapOf("query" to "Part of an app name or package")),
        "open_app" to Spec("Open one installed app. Check the returned foreground before interacting.", mapOf("app" to "Exact app name or package")),
        "inspect_window" to Spec("Get the foreground Android package and window focus.", mapOf(
            "detail" to "keyboard for keyboard visibility, or controls for visible control bounds and roles without text")),
        "open_deeplink" to Spec("Open a catalog destination, if enabled. Verify the resulting screen.", mapOf(
            "app" to "Exact package from find_app", "action" to "Exact advertised action", "keyword" to "Search term, or empty when not needed")),
        "system_navigation" to Spec("Use a system navigation action.", mapOf("action" to "home, back, recents or search")),
        "replace_text" to Spec("Replace the contents of the focused editor on the observed screen.", mapOf("text" to "New nonempty text")),
        "plan_task" to Spec("Start a new multi-target checklist for the current user request.", mapOf("targets" to "One exact app name or package per line. For items in one app use app | item.")),
        "record_result" to Spec("Record foreground evidence and return the next app, or deliver the spoken answer.", mapOf(
            "target" to "Exact planned line, empty for a standalone reply",
            "observation" to "Observed facts or visible blocker, empty for a standalone reply",
            "reply" to "Spoken conclusion for the last target or standalone reply, otherwise empty"))
    )
    val names get() = specs.keys

    fun declarations() = JSONArray().apply {
        for ((name, spec) in specs) {
            val properties = JSONObject()
            for ((field, description) in spec.fields) {
                properties.put(field, JSONObject().put("type", "string").put("description", description))
            }
            put(JSONObject().put("type", "function").put("name", name).put("description", spec.description)
                .put("parameters", JSONObject().put("type", "object").put("properties", properties)
                    .put("required", JSONArray(spec.fields.keys.toList()))))
        }
    }

    fun accepted(tools: JSONArray?): Set<String> = buildSet {
        if (tools == null) return@buildSet
        for (index in 0 until tools.length()) {
            val item = tools.opt(index)
            val name = if (item is JSONObject) item.optString("name") else item as? String ?: continue
            if (name in names) add(name)
        }
    }

    fun arguments(name: String, raw: Any?): JSONObject? {
        val spec = specs[name] ?: return null
        val obj = when (raw) {
            is JSONObject -> raw
            is String -> runCatching { JSONObject(raw) }.getOrNull()
            else -> null
        } ?: return null
        if (obj.length() != spec.fields.size) return null
        for (key in spec.fields.keys) {
            val value = obj.opt(key) as? String ?: return null
            val limit = when (key) {
                "text" -> 8192
                "targets" -> 16 * 162
                "observation" -> 512
                "reply" -> 1024
                "keyword" -> 256
                else -> 160
            }
            if (value.length > limit || (name != "record_result" && key != "keyword" && value.isBlank()) || '\u0000' in value) return null
        }
        if (name == "record_result") {
            val standalone = obj.getString("target").isEmpty()
            if (obj.getString(if (standalone) "reply" else "observation").isBlank()) return null
        }
        if (name == "inspect_window" && obj.getString("detail") !in setOf("keyboard", "controls")) return null
        return obj
    }

    fun failure(reason: String) = JSONObject().put("error", reason)

    /** Only the model chooses targets and supplies observations. Never infer success from a launch. */
    class Checklist {
        private val entries = linkedMapOf<String, String?>()
        val size get() = entries.size
        val remaining get() = entries.values.count { it == null }

        fun plan(targets: String): JSONObject {
            val lines = targets.trim().lines()
            if (lines.size !in 1..16) return failure("invalid_targets")
            val names = lines.map {
                it.trim().takeIf { name -> name.length in 1..160 && source(name).isNotEmpty() }
                    ?: return failure("invalid_target")
            }
            if (names.distinct().size != names.size) return failure("duplicate_target")
            // Retransmissions are deduplicated by call ID. A new plan must not
            // inherit prices or observations from a different request for the same apps.
            entries.clear()
            names.forEach { entries[it] = null }
            return snapshot()
        }

        fun pending(target: String) = target in entries && entries[target] == null

        fun source(target: String) = target.substringBefore('|').trim()

        fun snapshotWithError(code: String) = snapshot().put("error", code)

        fun report() = entries.entries.joinToString("\n") { (target, observation) -> "$target  $observation" }

        fun record(target: String, observation: String): JSONObject {
            if (!pending(target)) return snapshotWithError("target_not_pending")
            entries[target] = observation
            return snapshot()
        }

        private fun snapshot(): JSONObject {
            val pending = entries.filterValues { it == null }.keys.toList()
            return JSONObject()
                .put("next_target", pending.firstOrNull() ?: JSONObject.NULL)
                .put("next_app", pending.firstOrNull()?.let(::source) ?: JSONObject.NULL)
                .put("remaining", JSONArray(pending))
                .put("observations", JSONObject(entries.filterValues { it != null }))
        }
    }
}
