// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import android.os.Bundle
import com.droidance.runtime.RuntimeProcessClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class ProactiveRuleManager @Inject constructor(
    private val store: ProactiveRuleStore,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>,
    private val coordinator: dagger.Lazy<ProactiveCoordinator>
) {
    val rules: StateFlow<List<ProactiveRule>> get() = store.rules

    private val remote get() = runtimeClient.get().takeUnless { it.isOwner }

    fun upsert(rule: ProactiveRule): ProactiveRule {
        val normalized = rule.copy(updatedAtMs = System.currentTimeMillis())
        remote?.let { client ->
            val response = client.command("proactiveAdmin", Bundle().apply {
                putString("operation", "upsert")
                putString("rule", Json.encodeToString(normalized))
            })
            return Json.decodeFromString(requireNotNull(response.getString("rule")))
        }
        return store.upsert(normalized)
    }

    fun delete(id: String): Boolean = remote?.let { client ->
        client.command("proactiveAdmin", Bundle().apply {
            putString("operation", "delete")
            putString("id", id)
        }).getBoolean("result")
    } ?: store.delete(id)

    fun setEnabled(id: String, enabled: Boolean): Boolean = remote?.let { client ->
        client.command("proactiveAdmin", Bundle().apply {
            putString("operation", "enable")
            putString("id", id)
            putBoolean("enabled", enabled)
        }).getBoolean("result")
    } ?: store.setEnabled(id, enabled)

    fun runNow(ruleId: String): Boolean = remote?.let { client ->
        client.command("proactiveAdmin", Bundle().apply {
            putString("operation", "run_now")
            putString("id", ruleId)
        }).getBoolean("result")
    } ?: coordinator.get().runRuleNow(ruleId)
}

