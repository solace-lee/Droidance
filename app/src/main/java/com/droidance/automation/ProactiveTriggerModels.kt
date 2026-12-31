// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class ProactiveTriggerType {
    NOTIFICATION,
    CHARGING_CONNECTED,
    CHARGING_DISCONNECTED
}

@Serializable
data class ProactiveRule(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val instruction: String,
    val triggerType: ProactiveTriggerType = ProactiveTriggerType.NOTIFICATION,
    val packageFilter: String = "",
    val keyword: String = "",
    val excludeKeyword: String = "",
    /** False posts a suggestion notification; true runs the instruction in the serial Agent lane. */
    val autoRun: Boolean = false,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastTriggeredAtMs: Long = 0L,
    val triggerCount: Long = 0L
) {
    init {
        require(id.isNotBlank() && id.length <= 100) { "Proactive rule id is invalid" }
        require(title.isNotBlank() && title.length <= 160) { "Proactive rule title is invalid" }
        require(instruction.isNotBlank() && instruction.length <= 4_000) { "Proactive rule instruction is invalid" }
        require(packageFilter.length <= 160) { "Proactive package filter is too long" }
        require(keyword.length <= 200 && excludeKeyword.length <= 200) { "Proactive keyword filter is too long" }
        require(createdAtMs >= 0L && updatedAtMs >= 0L && lastTriggeredAtMs >= 0L && triggerCount >= 0L)
    }
}

@Serializable
enum class ProactivePendingState {
    QUEUED,
    RUNNING
}

@Serializable
data class ProactivePendingEvent(
    val id: String,
    val ruleId: String,
    val ruleTitle: String,
    val instruction: String,
    val source: String,
    val eventTitle: String = "",
    val eventContent: String = "",
    val fingerprint: String,
    val occurredAtMs: Long,
    val queuedAtMs: Long = System.currentTimeMillis(),
    val state: ProactivePendingState = ProactivePendingState.QUEUED
) {
    init {
        require(id.isNotBlank() && ruleId.isNotBlank() && instruction.isNotBlank() && fingerprint.isNotBlank())
        require(source.length <= 120 && eventTitle.length <= 500 && eventContent.length <= 2_000)
    }
}

object ProactiveSessionIds {
    fun threadId(ruleId: String): String = UUID.nameUUIDFromBytes(
        "proactive:${ruleId.trim().lowercase()}".toByteArray(StandardCharsets.UTF_8)
    ).toString()
}

object ProactiveRuleMatcher {
    fun matches(
        rule: ProactiveRule,
        packageName: String,
        appName: String,
        title: String,
        content: String,
        ownPackageName: String
    ): Boolean {
        if (rule.triggerType != ProactiveTriggerType.NOTIFICATION || !rule.enabled) return false
        if (packageName == ownPackageName) return false
        val packageFilter = rule.packageFilter.trim()
        if (packageFilter.isNotBlank() &&
            !packageName.equals(packageFilter, ignoreCase = true) &&
            !appName.contains(packageFilter, ignoreCase = true)
        ) return false
        val haystack = "$title\n$content"
        val required = rule.keyword.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        if (required.any { !haystack.contains(it, ignoreCase = true) }) return false
        val excluded = rule.excludeKeyword.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        return excluded.none { haystack.contains(it, ignoreCase = true) }
    }
}

