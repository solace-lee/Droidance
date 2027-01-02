// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.knowledge.device

import com.droidance.core.knowledge.memory.tokenizeMemoryQuery
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
data class AppAdapterAction(
    val name: String,
    val description: String,
    val steps: List<String> = emptyList(),
    val safeToRunWithoutConfirmation: Boolean = true
)

@Serializable
data class AppAdapterPage(
    val id: String,
    val title: String,
    val signals: List<String> = emptyList(),
    val actions: List<AppAdapterAction> = emptyList(),
    val verification: List<String> = emptyList()
)

@Serializable
data class AppAdapterDefinition(
    val id: String,
    val appName: String,
    val packageNames: List<String>,
    val description: String,
    val testedVersions: List<String> = emptyList(),
    val minimumVersion: String? = null,
    val pages: List<AppAdapterPage> = emptyList(),
    val fallbackHint: String = ""
)

enum class AppAdapterFreshness {
    CURRENT,
    STALE,
    UNKNOWN
}

data class AppAdapterMatch(
    val adapter: AppAdapterDefinition,
    val packageName: String,
    val installedVersion: String?,
    val freshness: AppAdapterFreshness,
    val matchedPage: AppAdapterPage?,
    val score: Int
)

object BuiltInAppAdapters {
    val all: List<AppAdapterDefinition> = listOf(
        AppAdapterDefinition(
            id = "wechat",
            appName = "微信",
            packageNames = listOf("com.tencent.mm"),
            description = "WeChat contacts, chats, search and message sending.",
            testedVersions = listOf("8.0"),
            pages = listOf(
                AppAdapterPage(
                    id = "home",
                    title = "聊天列表",
                    signals = listOf("微信", "聊天", "通讯录", "发现", "我"),
                    actions = listOf(
                        AppAdapterAction("search", "点击搜索并输入联系人或群名", listOf("tap search", "type_text query", "observe results")),
                        AppAdapterAction("open_chat", "打开指定联系人会话", listOf("search contact", "tap exact result", "verify chat title")),
                        AppAdapterAction("send_message", "向已确认的会话发送用户给定内容", listOf("verify recipient", "tap input", "type message", "tap send"), safeToRunWithoutConfirmation = false)
                    ),
                    verification = listOf("chat title matches recipient", "sent message appears in conversation")
                ),
                AppAdapterPage(
                    id = "contacts",
                    title = "通讯录",
                    signals = listOf("通讯录", "联系人", "新的朋友", "群聊", "标签"),
                    actions = listOf(AppAdapterAction("find_contact", "查找联系人或按名字搜索并确认唯一匹配", listOf("tap search", "type name", "verify unique result")))
                ),
                AppAdapterPage(
                    id = "chat",
                    title = "聊天会话",
                    signals = listOf("发送", "语音", "表情", "输入"),
                    actions = listOf(AppAdapterAction("send_message", "输入并发送消息", safeToRunWithoutConfirmation = false))
                )
            ),
            fallbackHint = "If selectors or layout differ, observe the fresh screen and use accessibility/OCR text anchors."
        ),
        AppAdapterDefinition(
            id = "alipay",
            appName = "支付宝",
            packageNames = listOf("com.eg.android.AlipayGphone"),
            description = "Alipay home, scan, payment and card pages.",
            testedVersions = listOf("10."),
            pages = listOf(
                AppAdapterPage(
                    id = "home",
                    title = "首页",
                    signals = listOf("扫一扫", "收付款", "出行", "卡包"),
                    actions = listOf(AppAdapterAction("open_scan", "打开扫一扫"), AppAdapterAction("open_cards", "打开卡包"))
                ),
                AppAdapterPage(
                    id = "payment",
                    title = "付款/转账",
                    signals = listOf("付款", "转账", "金额", "确认"),
                    actions = listOf(AppAdapterAction("pay", "付款或转账", safeToRunWithoutConfirmation = false)),
                    verification = listOf("amount and recipient match user input", "explicit confirmation before payment")
                )
            ),
            fallbackHint = "Never automate payment confirmation without an explicit user confirmation boundary."
        ),
        AppAdapterDefinition(
            id = "android_settings",
            appName = "设置",
            packageNames = listOf("com.android.settings", "com.google.android.settings"),
            description = "Android system settings for network, Bluetooth, apps and battery.",
            testedVersions = listOf("14", "15"),
            pages = listOf(
                AppAdapterPage("network", "网络和互联网", listOf("WLAN", "Wi-Fi", "移动网络", "热点")),
                AppAdapterPage("bluetooth", "蓝牙", listOf("蓝牙", "已配对的设备")),
                AppAdapterPage("apps", "应用", listOf("应用", "应用管理", "默认应用")),
                AppAdapterPage("battery", "电池", listOf("电池", "电池优化", "耗电"))
            ),
            fallbackHint = "Settings labels vary by vendor. Search the settings page by visible text."
        ),
        AppAdapterDefinition(
            id = "messages",
            appName = "短信",
            packageNames = listOf(
                "com.google.android.apps.messaging",
                "com.android.mms",
                "com.samsung.android.messaging"
            ),
            description = "SMS conversation list and message composer.",
            testedVersions = listOf(),
            pages = listOf(
                AppAdapterPage("conversation", "短信会话", listOf("发送", "短信", "输入"), actions = listOf(
                    AppAdapterAction("send_sms", "发送短信", safeToRunWithoutConfirmation = false)
                ))
            ),
            fallbackHint = "Confirm recipient before sending any message."
        ),
        AppAdapterDefinition(
            id = "phone",
            appName = "电话",
            packageNames = listOf(
                "com.android.dialer",
                "com.google.android.dialer",
                "com.samsung.android.dialer"
            ),
            description = "Dialer keypad, contacts and call history.",
            pages = listOf(AppAdapterPage("dialer", "拨号", listOf("拨号", "通话", "联系人"))),
            fallbackHint = "Confirm the number before placing a call."
        ),
        AppAdapterDefinition(
            id = "amap",
            appName = "高德地图",
            packageNames = listOf("com.autonavi.minimap"),
            description = "Amap search, place details and route planning.",
            pages = listOf(
                AppAdapterPage("home", "地图首页", listOf("搜索地点", "路线", "打车")),
                AppAdapterPage("route", "路线规划", listOf("开始导航", "公交", "驾车", "步行"))
            )
        )
    )
}

object AppAdapterRegistry {
    fun list(): List<AppAdapterDefinition> = BuiltInAppAdapters.all

    fun resolve(
        packageName: String?,
        installedVersion: String?,
        query: String = "",
        installedPackages: Set<String> = emptySet()
    ): List<AppAdapterMatch> {
        val normalizedPackage = packageName?.trim()?.takeIf(String::isNotBlank)
        val tokens = tokenizeMemoryQuery(query)
        return BuiltInAppAdapters.all.mapNotNull { adapter ->
            val targetPackage = when {
                normalizedPackage != null && adapter.packageNames.any { it.equals(normalizedPackage, ignoreCase = true) } ->
                    normalizedPackage
                normalizedPackage != null -> return@mapNotNull null
                else -> adapter.packageNames.firstOrNull { it in installedPackages || installedPackages.isEmpty() }
                    ?: return@mapNotNull null
            }
            val pageTokens = tokens.filterNot {
                it.equals(adapter.appName.lowercase(Locale.ROOT), ignoreCase = true) ||
                    it.equals(adapter.id.lowercase(Locale.ROOT), ignoreCase = true)
            }
            val page = adapter.pages.maxByOrNull { pageScore(it, pageTokens) }
                ?.takeIf { pageTokens.isEmpty() || pageScore(it, pageTokens) > 0 }
            val score = adapterScore(adapter, tokens, page) +
                if (normalizedPackage != null) 40 else 0
            AppAdapterMatch(
                adapter = adapter,
                packageName = targetPackage,
                installedVersion = installedVersion,
                freshness = freshness(adapter, installedVersion),
                matchedPage = page,
                score = score
            )
        }.filter { normalizedPackage != null || tokens.isEmpty() || it.score > 0 }
            .sortedWith(compareByDescending<AppAdapterMatch> { it.score }.thenBy { it.adapter.appName })
    }

    fun render(match: AppAdapterMatch): String {
        val adapter = match.adapter
        val version = match.installedVersion?.takeIf(String::isNotBlank) ?: "unknown"
        return buildString {
            appendLine("<app_adapter trust=\"builtin_reference\" verify_on_screen=\"true\">")
            appendLine("id=${adapter.id}; app=${adapter.appName}; package=${match.packageName}; version=$version")
            appendLine("freshness=${match.freshness.name}; tested_versions=${adapter.testedVersions.joinToString()}")
            appendLine("description=${adapter.description}")
            match.matchedPage?.let { page ->
                appendLine("page=${page.id}; title=${page.title}; signals=${page.signals.joinToString(" | ")}")
                page.actions.take(6).forEach { action ->
                    appendLine("action=${action.name}; safe_without_confirmation=${action.safeToRunWithoutConfirmation}; ${action.description}")
                    if (action.steps.isNotEmpty()) appendLine("steps=${action.steps.joinToString(" -> ")}")
                }
                if (page.verification.isNotEmpty()) appendLine("verify=${page.verification.joinToString("; ")}")
            }
            if (adapter.fallbackHint.isNotBlank()) appendLine("fallback=${adapter.fallbackHint}")
            append("</app_adapter>")
        }
    }

    private fun pageScore(page: AppAdapterPage, tokens: List<String>): Int {
        if (tokens.isEmpty()) return 0
        val primary = buildString {
            append(page.id); append(' '); append(page.title); append(' ')
            append(page.signals.joinToString(" "))
        }.lowercase(Locale.ROOT)
        val secondary = buildString {
            append(page.actions.joinToString(" ") { it.name + " " + it.description + " " + it.steps.joinToString(" ") })
        }.lowercase(Locale.ROOT)
        return tokens.sumOf { token ->
            when {
                primary.contains(token) -> token.length * 5
                secondary.contains(token) -> token.length * 2
                else -> 0
            }
        }
    }

    private fun adapterScore(
        adapter: AppAdapterDefinition,
        tokens: List<String>,
        page: AppAdapterPage?
    ): Int {
        if (tokens.isEmpty()) return 1
        val searchable = buildString {
            append(adapter.id); append(' '); append(adapter.appName); append(' '); append(adapter.description)
            if (page != null) {
                append(' '); append(page.title); append(' '); append(page.signals.joinToString(" "))
            }
        }.lowercase(Locale.ROOT)
        return tokens.sumOf { token -> if (searchable.contains(token)) token.length * 4 else 0 }
    }

    private fun freshness(adapter: AppAdapterDefinition, version: String?): AppAdapterFreshness {
        val installed = version?.trim()?.takeIf(String::isNotBlank) ?: return AppAdapterFreshness.UNKNOWN
        if (adapter.testedVersions.isEmpty()) return AppAdapterFreshness.UNKNOWN
        if (adapter.testedVersions.any { installed.startsWith(it, ignoreCase = true) }) {
            return AppAdapterFreshness.CURRENT
        }
        val minimum = adapter.minimumVersion
        if (minimum != null && compareVersions(installed, minimum) >= 0) return AppAdapterFreshness.CURRENT
        return AppAdapterFreshness.STALE
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = versionParts(left)
        val b = versionParts(right)
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            val diff = a.getOrElse(index) { 0 }.compareTo(b.getOrElse(index) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun versionParts(value: String): List<Int> =
        value.split(Regex("[^0-9]+")).mapNotNull(String::toIntOrNull)
}
