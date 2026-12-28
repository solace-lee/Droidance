// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0
package com.droidance.runtime

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

/** Never persist or return node text, descriptions, IDs, passwords, or another app's controls. */
internal object LiveWindowControls {
    private val bounds = Regex("""\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")

    fun read(raw: String, foreground: String): String? = runCatching {
        val start = raw.indexOf("<hierarchy")
        val end = raw.lastIndexOf("</hierarchy>")
        if (start < 0 || end <= start) return null
        val parser = Xml.newPullParser()
        parser.setInput(raw.substring(start, end + "</hierarchy>".length).reader())
        val result = JSONArray()
        while (parser.next() != XmlPullParser.END_DOCUMENT && result.length() < 48) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "node") continue
            fun attr(name: String) = parser.getAttributeValue(null, name)
            if (attr("package") != foreground || attr("enabled") != "true" || attr("password") == "true" ||
                attr("visible-to-user") == "false") continue
            val actions = listOf("clickable", "scrollable", "long-clickable", "focused").filter { attr(it) == "true" }
            if (actions.isEmpty()) continue
            val rect = bounds.matchEntire(attr("bounds").orEmpty())?.groupValues?.drop(1)?.map(String::toInt) ?: continue
            if (rect[0] >= rect[2] || rect[1] >= rect[3]) continue
            result.put(JSONObject().put("bounds", JSONArray(rect)).put("flags", JSONArray(actions)))
        }
        result.toString()
    }.getOrNull()
}
