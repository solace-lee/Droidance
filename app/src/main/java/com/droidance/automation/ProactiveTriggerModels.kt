// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import java.nio.charset.StandardCharsets
import java.time.LocalTime
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ProactiveTriggerType {
    NOTIFICATION,
    CHARGING_CONNECTED,
    CHARGING_DISCONNECTED,
    WIFI_CONNECTED,
    WIFI_DISCONNECTED,
    BLUETOOTH_CONNECTED,
    BLUETOOTH_DISCONNECTED,
    TIME_DAILY,
    BATTERY_LOW,
    BATTERY_CHARGED,
    APP_FOREGROUND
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
    /** Optional SSID substring for WiFi triggers. */
    val networkNameFilter: String = "",
    /** Optional Bluetooth device name substring. */
    val deviceNameFilter: String = "",
    /** HH:mm local time for TIME_DAILY. */
    val timeOfDay: String = "",
    /** Low-battery percentage threshold for BATTERY_LOW. */
    val batteryThreshold: Int = 20,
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
        require(networkNameFilter.length <= 120) { "Proactive network filter is too long" }
        require(deviceNameFilter.length <= 120) { "Proactive Bluetooth filter is too long" }
        require(timeOfDay.isBlank() || runCatching { LocalTime.parse(timeOfDay) }.isSuccess) {
            "Proactive daily time must be HH:mm"
        }
        require(batteryThreshold in 1..100) { "Proactive battery threshold must be 1..100" }
        require(createdAtMs >= 0L && updatedAtMs >= 0L && lastTriggeredAtMs >= 0L && triggerCount >= 0L)
    }
}

@Serializable
data class ProactiveEvent(
    val type: ProactiveTriggerType,
    val source: String,
    val title: String = "",
    val content: String = "",
    val packageName: String = "",
    val networkName: String = "",
    val deviceName: String = "",
    val batteryPercent: Int = -1,
    val fingerprint: String = "",
    val occurredAtMs: Long = System.currentTimeMillis()
)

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

object ProactiveEventMatcher {
    fun matches(
        rule: ProactiveRule,
        event: ProactiveEvent,
        appName: String = "",
        ownPackageName: String = ""
    ): Boolean {
        if (!rule.enabled || rule.triggerType != event.type) return false
        if (event.packageName.isNotBlank() && event.packageName == ownPackageName) return false
        return when (event.type) {
            ProactiveTriggerType.NOTIFICATION -> {
                ProactiveRuleMatcher.matches(
                    rule = rule,
                    packageName = event.packageName,
                    appName = appName.ifBlank { event.title.substringBefore(':') },
                    title = event.title,
                    content = event.content,
                    ownPackageName = ownPackageName
                )
            }
            ProactiveTriggerType.WIFI_CONNECTED,
            ProactiveTriggerType.WIFI_DISCONNECTED -> {
                val filter = rule.networkNameFilter.trim()
                filter.isBlank() || event.networkName.contains(filter, ignoreCase = true)
            }
            ProactiveTriggerType.BLUETOOTH_CONNECTED,
            ProactiveTriggerType.BLUETOOTH_DISCONNECTED -> {
                val filter = rule.deviceNameFilter.trim()
                filter.isBlank() || event.deviceName.contains(filter, ignoreCase = true)
            }
            ProactiveTriggerType.BATTERY_LOW -> {
                event.batteryPercent in 0..rule.batteryThreshold
            }
            ProactiveTriggerType.BATTERY_CHARGED -> {
                event.batteryPercent < 0 || event.batteryPercent >= 100
            }
            ProactiveTriggerType.APP_FOREGROUND -> {
                val filter = rule.packageFilter.trim()
                filter.isBlank() ||
                    event.packageName.equals(filter, ignoreCase = true) ||
                    appName.contains(filter, ignoreCase = true) ||
                    event.title.contains(filter, ignoreCase = true)
            }
            ProactiveTriggerType.TIME_DAILY,
            ProactiveTriggerType.CHARGING_CONNECTED,
            ProactiveTriggerType.CHARGING_DISCONNECTED -> true
        }
    }

    fun isDailyTimeDue(rule: ProactiveRule, minuteKey: String): Boolean {
        if (!rule.enabled || rule.triggerType != ProactiveTriggerType.TIME_DAILY) return false
        val target = rule.timeOfDay.trim().take(5)
        return target.length == 5 && target == minuteKey
    }
}

