// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.device

/**
 * Keeps background work in the virtual display unless the user explicitly asks for the
 * physical display. The patterns are intentionally directive and conservative: mentioning
 * a screen or floating window in a question must not pull a normal task onto the main screen.
 */
object ExecutionSpaceRequestPolicy {
    private val chineseForeground = Regex(
        """(?:把|将|让|请|帮我|给我|打开|切到|切换到|换到|回到|放到|置于|送到|拉到|带到).{0,20}(?:前台|主屏|主屏幕)"""
    )
    private val chineseFloat = Regex(
        """(?:把.{0,16}(?:变成|做成|切到|放到)|你.{0,8}(?:变成|成为|切成|切到|进入|保持|做)|变成|成为|开启|打开|显示|保持|收起|关闭|隐藏|退出).{0,12}(?:浮窗|悬浮窗|小窗模式)"""
    )
    private val englishForeground = Regex(
        """\b(?:bring|put|send|move|switch|open|launch|return)\b.{0,48}\b(?:foreground|front|main screen)\b""",
        RegexOption.IGNORE_CASE
    )
    private val englishFloat = Regex(
        """\b(?:become|be|stay|keep|open|show|close|hide|dismiss|exit|turn)\b.{0,36}\b(?:floating window|floating mode|float|overlay window|overlay mode)\b""",
        RegexOption.IGNORE_CASE
    )
    private val englishFloatSelf = Regex(
        """\bfloat\s+(?:yourself|droidance)\b""",
        RegexOption.IGNORE_CASE
    )

    fun requiresMainScreen(text: String): Boolean {
        val query = text.trim()
        if (query.isEmpty()) return false
        return chineseForeground.containsMatchIn(query) ||
            chineseFloat.containsMatchIn(query) ||
            englishForeground.containsMatchIn(query) ||
            englishFloat.containsMatchIn(query) ||
            englishFloatSelf.containsMatchIn(query)
    }
}
