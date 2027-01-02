// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.knowledge.routing

import com.droidance.core.knowledge.memory.PersonalMemoryCommand
import com.droidance.core.knowledge.memory.PersonalMemoryCommandParser
import java.util.Locale

enum class SystemPanelKind {
    WIFI,
    BLUETOOTH,
    BATTERY
}

enum class MessageChannel {
    WECHAT,
    SMS
}

sealed interface LocalIntent {
    data class OpenApp(val appQuery: String) : LocalIntent
    data class OpenSystemPanel(val panel: SystemPanelKind) : LocalIntent
    data class SetAlarm(val hour: Int, val minute: Int, val label: String = "") : LocalIntent
    data class RememberMemory(val command: PersonalMemoryCommand.Remember) : LocalIntent
    data class ForgetMemory(val query: String) : LocalIntent
    data class SendMessage(
        val target: String,
        val channel: MessageChannel,
        val message: String
    ) : LocalIntent
}

data class LocalIntentRoute(
    val intent: LocalIntent,
    val normalizedPrompt: String,
    val confidence: Double
)

object LocalIntentRouter {
    private val openAppPrefixes = listOf("请打开", "帮我打开", "打开", "启动", "切换到", "切到", "进入")
    private val bringToFront = Regex("""^(?:请|帮我)?(?:把|将)?(.{1,40}?)(?:放到前台|放前台|切到前台|调到前台|打开)$""")
    private val alarmRegex = Regex(
        """^(?:请|帮我)?(?:设置|定|设)?(?:一个|个)?(?:明天|今天|今晚|明早)?\s*(\d{1,2})\s*(?:点|[:：])\s*(\d{1,2})?\s*(半)?\s*(?:的)?闹钟(.*)$"""
    )
    private val messageRegex = Regex(
        """^(?:请|帮我)?(?:给|向|跟|和)(.{1,40}?)(?:发(?:个|条)?微信|微信发消息|发(?:个|条)?短信|发(?:个|条)?消息|发信息)(?:说|讲|告诉(?:他|她)?|内容(?:是)?|[:：])?(.+)$"""
    )
    private val replyRegex = Regex(
        """^(?:请|帮我)?回复(.{1,40}?)(?:说|[:：])(.+)$"""
    )

    fun parse(raw: String): LocalIntentRoute? {
        val input = raw.trim().trimEnd('。', '.', '！', '!')
        if (input.length < 2) return null
        PersonalMemoryCommandParser.parse(input)?.let { command ->
            return when (command) {
                is PersonalMemoryCommand.Remember -> LocalIntentRoute(
                    LocalIntent.RememberMemory(command),
                    "remember:${command.scope.name}:${command.target}:${command.content}",
                    1.0
                )
                is PersonalMemoryCommand.Forget -> LocalIntentRoute(
                    LocalIntent.ForgetMemory(command.query),
                    "forget:${command.query}",
                    1.0
                )
            }
        }
        parsePanel(input)?.let { return it }
        parseAlarm(input)?.let { return it }
        parseMessage(input)?.let { return it }
        parseOpenApp(input)?.let { return it }
        return null
    }

    private fun parsePanel(input: String): LocalIntentRoute? {
        val lower = input.lowercase(Locale.ROOT)
        val isSettings = lower.contains("设置") || lower.contains("面板") ||
            lower.contains("打开") || lower.contains("切换")
        if (!isSettings) return null
        val panel = when {
            listOf("wifi", "wi-fi", "无线网络", "无线网", "wlan").any(lower::contains) -> SystemPanelKind.WIFI
            listOf("蓝牙", "bluetooth").any(lower::contains) -> SystemPanelKind.BLUETOOTH
            listOf("电池", "省电", "battery").any(lower::contains) -> SystemPanelKind.BATTERY
            else -> return null
        }
        return LocalIntentRoute(LocalIntent.OpenSystemPanel(panel), "open_panel:${panel.name}", 0.98)
    }

    private fun parseAlarm(input: String): LocalIntentRoute? {
        val match = alarmRegex.matchEntire(input) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull()
            ?: if (match.groupValues[3].isNotBlank()) 30 else 0
        if (minute !in 0..59) return null
        if (input.contains("下午") || input.contains("晚上")) {
            if (hour in 1..11) hour += 12
        }
        if (hour !in 0..23) return null
        return LocalIntentRoute(
            LocalIntent.SetAlarm(hour, minute, match.groupValues[4].trim()),
            "set_alarm:${"%02d".format(hour)}:${"%02d".format(minute)}",
            0.96
        )
    }

    private fun parseMessage(input: String): LocalIntentRoute? {
        val match = messageRegex.matchEntire(input) ?: replyRegex.matchEntire(input) ?: return null
        val target = match.groupValues[1].trim().trim('，', ',', ' ', '"', '“', '”')
        val message = match.groupValues[2].trim()
        if (target.isBlank() || message.isBlank()) return null
        val channel = if (input.contains("短信")) MessageChannel.SMS else MessageChannel.WECHAT
        return LocalIntentRoute(
            LocalIntent.SendMessage(target, channel, message.take(1000)),
            "message:${channel.name}:$target:$message",
            0.94
        )
    }

    private fun parseOpenApp(input: String): LocalIntentRoute? {
        bringToFront.matchEntire(input)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isNotBlank() && query !in listOf("设置面板", "wifi", "蓝牙")) {
                return LocalIntentRoute(LocalIntent.OpenApp(query), "open_app:$query", 0.95)
            }
        }
        openAppPrefixes.forEach { prefix ->
            if (input.startsWith(prefix)) {
                val query = input.substring(prefix.length)
                    .trim()
                    .removeSuffix("应用")
                    .removeSuffix("app")
                    .trim()
                if (query.isNotBlank() && query.length <= 40) {
                    return LocalIntentRoute(LocalIntent.OpenApp(query), "open_app:$query", 0.9)
                }
            }
        }
        return null
    }
}
