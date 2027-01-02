// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.Settings
import com.droidance.core.device.config.InstalledAppsManager
import com.droidance.core.knowledge.memory.PersonalMemoryCommand
import com.droidance.core.knowledge.memory.PersonalMemoryRejectedException
import com.droidance.core.knowledge.routing.LocalIntent
import com.droidance.core.knowledge.routing.LocalIntentRouter
import com.droidance.core.knowledge.routing.MessageChannel
import com.droidance.core.knowledge.routing.SystemPanelKind
import com.droidance.memory.PersonalMemoryStore
import com.droidance.voicecontacts.LocalVoiceContactRepository
import com.droidance.voicecontacts.VoiceContactResolutionStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class LocalCommandResult(
    val reply: String,
    val followUpPrompt: String? = null
)

@Singleton
class LocalVoiceCommandHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val personalMemory: PersonalMemoryStore,
    private val voiceContacts: LocalVoiceContactRepository,
    private val installedApps: InstalledAppsManager
) {
    suspend fun handle(raw: String): LocalCommandResult? {
        val route = LocalIntentRouter.parse(raw) ?: return null
        return when (val intent = route.intent) {
            is LocalIntent.RememberMemory -> remember(intent.command)
            is LocalIntent.ForgetMemory -> forget(intent.query)
            is LocalIntent.OpenSystemPanel -> openPanel(intent.panel)
            is LocalIntent.SetAlarm -> setAlarm(intent.hour, intent.minute, intent.label)
            is LocalIntent.OpenApp -> openApp(intent.appQuery)
            is LocalIntent.SendMessage -> sendMessage(intent)
        }
    }

    private fun remember(command: PersonalMemoryCommand.Remember): LocalCommandResult {
        return try {
            personalMemory.upsert(
                content = command.content,
                scope = command.scope,
                target = command.target,
                source = "voice"
            )
            LocalCommandResult("好的，已经记住。")
        } catch (_: PersonalMemoryRejectedException) {
            LocalCommandResult("这类敏感信息不会写入记忆。")
        } catch (_: Exception) {
            LocalCommandResult("这条记忆暂时没有保存成功。")
        }
    }

    private fun forget(query: String): LocalCommandResult {
        val removed = runCatching { personalMemory.forget(query) }.getOrDefault(0)
        return LocalCommandResult(
            if (removed > 0) "已忘掉 $removed 条相关记忆。"
            else "没有找到匹配的记忆。"
        )
    }

    private fun openPanel(panel: SystemPanelKind): LocalCommandResult? {
        val action = when (panel) {
            SystemPanelKind.WIFI -> Settings.ACTION_WIFI_SETTINGS
            SystemPanelKind.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SystemPanelKind.BATTERY -> Settings.ACTION_BATTERY_SAVER_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (start(intent)) {
            return LocalCommandResult(
                when (panel) {
                    SystemPanelKind.WIFI -> "已打开 WiFi 面板。"
                    SystemPanelKind.BLUETOOTH -> "已打开蓝牙面板。"
                    SystemPanelKind.BATTERY -> "已打开电池设置。"
                }
            )
        }
        val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (start(fallback)) LocalCommandResult("已打开系统设置。") else null
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): LocalCommandResult? {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(80))
        return if (start(intent)) {
            LocalCommandResult("已打开 ${"%02d:%02d".format(hour, minute)} 的闹钟设置。")
        } else null
    }

    private suspend fun openApp(query: String): LocalCommandResult? {
        val candidates = runCatching { installedApps.findCandidates(query) }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return null
        if (candidates.size > 1) {
            val names = candidates.take(4).joinToString("、") { it.label }
            return LocalCommandResult("找到多个应用：$names。请说得更具体一些。")
        }
        val app = candidates.single()
        val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            ?: return null
        return if (start(launch)) {
            LocalCommandResult("已把${app.label}放到前台。")
        } else null
    }

    private suspend fun sendMessage(intent: LocalIntent.SendMessage): LocalCommandResult? {
        val resolution = runCatching { voiceContacts.resolve(intent.target) }.getOrNull() ?: return null
        return when (resolution.status) {
            VoiceContactResolutionStatus.AMBIGUOUS -> LocalCommandResult(
                "找到多个相似联系人：" + resolution.candidates.take(3).joinToString("、") { it.displayName } +
                    "。请说明具体是哪一位。"
            )
            VoiceContactResolutionStatus.NONE,
            VoiceContactResolutionStatus.LOW_CONFIDENCE -> null
            VoiceContactResolutionStatus.UNIQUE -> {
                val contact = resolution.candidates.firstOrNull() ?: return null
                if (intent.channel == MessageChannel.WECHAT) {
                    val launch = context.packageManager.getLaunchIntentForPackage(WECHAT_PACKAGE)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        ?: return null
                    if (!start(launch)) return null
                    LocalCommandResult(
                        reply = "已打开微信，正在为${contact.displayName}准备消息。",
                        followUpPrompt = "当前已打开微信。请给联系人「${contact.displayName}」发送消息：" +
                            "${intent.message.take(1000)}。发送前核对会话名称；如果找不到该联系人或无法确认，请停止并告诉我。"
                    )
                } else {
                    LocalCommandResult(
                        reply = "已识别联系人${contact.displayName}。",
                        followUpPrompt = "请通过短信给联系人「${contact.displayName}」发送消息：${intent.message.take(1000)}。" +
                            "发送前核对收件人；如果不能确认号码，请先询问我。"
                    )
                }
            }
        }
    }

    private fun start(intent: Intent): Boolean = runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
    }
}
