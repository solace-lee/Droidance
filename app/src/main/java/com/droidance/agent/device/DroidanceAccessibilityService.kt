// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.droidance.core.agent.tools.AccessibilityObservedNode
import com.droidance.core.agent.tools.AccessibilityObservationFormatter
import com.droidance.core.agent.tools.AccessibilityScreenSnapshot
import kotlin.math.roundToInt

/**
 * Optional semantic screen source for the hybrid observation pipeline.
 *
 * It reads only the display selected by the running execution and never returns password text.
 * Pixel capture remains responsible for screenshots and any page that exposes no useful nodes.
 */
class DroidanceAccessibilityService : AccessibilityService() {
    private val captureLock = Any()
    @Volatile private var lastForegroundPackage: String? = null
    @Volatile private var lastForegroundEventAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return
        val now = System.currentTimeMillis()
        if (pkg == lastForegroundPackage && now - lastForegroundEventAtMs < FOREGROUND_DEBOUNCE_MS) return
        lastForegroundPackage = pkg
        lastForegroundEventAtMs = now
        runCatching {
            sendBroadcast(
                Intent(this, com.droidance.automation.ProactiveEventReceiver::class.java)
                    .setAction(com.droidance.automation.ProactiveEventReceiver.ACTION_APP_FOREGROUND)
                    .putExtra(com.droidance.automation.ProactiveEventReceiver.EXTRA_PACKAGE_NAME, pkg)
            )
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeService === this) activeService = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    internal fun captureScreenSnapshot(
        displayId: Int,
        width: Int,
        height: Int
    ): AccessibilityScreenSnapshot? {
        if (width <= 0 || height <= 0) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && displayId != 0) return null
        return synchronized(captureLock) {
            captureSnapshotLocked(displayId, width, height)
        }
    }

    private fun captureSnapshotLocked(
        displayId: Int,
        width: Int,
        height: Int
    ): AccessibilityScreenSnapshot? {
        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        val displayWindows = allWindows.filter { window ->
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R || window.displayId == displayId
        }
        if (displayWindows.isEmpty()) return null
        val candidates = displayWindows
            .filter { it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer }
            )
        for (window in candidates) {
            val root = runCatching { window.root }.getOrNull() ?: continue
            try {
                val rootPackage = runCatching { root.packageName?.toString() }.getOrNull()
                if (!isEligibleWindow(window, rootPackage)) continue
                val collector = NodeCollector(packageName, width, height)
                collector.traverse(root)
                if (collector.nodes.isEmpty()) continue
                val rootClass = runCatching { root.className?.toString() }.getOrNull()
                    ?.takeIf(String::isNotBlank)
                return AccessibilityScreenSnapshot(
                    displayId = displayId,
                    packageName = rootPackage,
                    className = rootClass,
                    capturedAtMs = System.currentTimeMillis(),
                    width = width,
                    height = height,
                    nodes = collector.nodes,
                    visitedNodeCount = collector.visitedNodeCount,
                    truncated = collector.truncated
                )
            } finally {
                recycle(root)
            }
        }
        return null
    }

    private fun isEligibleWindow(window: AccessibilityWindowInfo, packageName: String?): Boolean =
        !packageName.isNullOrBlank() &&
            packageName != this.packageName &&
            (packageName != "com.android.systemui" || window.isFocused || window.isActive)

    private class NodeCollector(
        private val ownPackage: String,
        private val screenWidth: Int,
        private val screenHeight: Int
    ) {
        val nodes = ArrayList<AccessibilityObservedNode>()
        var visitedNodeCount = 0
            private set
        var truncated = false
            private set

        private val displayBounds = Rect(0, 0, screenWidth, screenHeight)
        private val seen = HashMap<String, Int>()

        fun traverse(root: AccessibilityNodeInfo) {
            walk(root, depth = 0, clickableAncestor = null, editableAncestor = null)
        }

        private fun walk(
            node: AccessibilityNodeInfo,
            depth: Int,
            clickableAncestor: Rect?,
            editableAncestor: Rect?
        ) {
            if (nodes.size >= AccessibilityObservationFormatter.MAX_NODES ||
                visitedNodeCount >= MAX_VISITED_NODES ||
                depth > MAX_DEPTH
            ) {
                truncated = true
                return
            }
            visitedNodeCount += 1

            val rawBounds = Rect()
            runCatching { node.getBoundsInScreen(rawBounds) }
            val bounds = Rect(rawBounds).apply { intersect(displayBounds) }
            val hasBounds = !bounds.isEmpty

            val ownClickable = runCatching { node.isClickable }.getOrDefault(false) && hasBounds
            val ownEditable = runCatching { node.isEditable }.getOrDefault(false) && hasBounds
            val ownScrollable = runCatching { node.isScrollable }.getOrDefault(false)
            val checkable = runCatching { node.isCheckable }.getOrDefault(false)
            val checked = checkable && runCatching { node.isChecked }.getOrDefault(false)
            val effectiveClickable = ownClickable || clickableAncestor != null
            val effectiveEditable = ownEditable || editableAncestor != null

            val password = runCatching { node.isPassword }.getOrDefault(false)
            val text = if (password) "" else nodeText(node) { it.text }
            val description = if (password) "" else nodeText(node) { it.contentDescription }
            val hint = if (!password && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nodeText(node) { it.hintText }
            } else ""
            val resourceId = runCatching { node.viewIdResourceName }.getOrNull().orEmpty()
            val className = runCatching { node.className }.getOrNull()?.toString().orEmpty()
            val hasLabel = text.isNotBlank() || description.isNotBlank() || hint.isNotBlank() || password
            val semanticControl = effectiveClickable || effectiveEditable || checkable || ownScrollable
            val actionBounds = when {
                ownEditable -> bounds
                editableAncestor != null && hasLabel -> editableAncestor
                hasLabel -> bounds
                ownClickable -> bounds
                clickableAncestor != null -> clickableAncestor
                else -> bounds
            }

            if (hasBounds && (hasLabel || semanticControl && resourceId.isNotBlank())) {
                val safeBounds = Rect(actionBounds).apply { intersect(displayBounds) }
                if (!safeBounds.isEmpty) {
                    val observed = AccessibilityObservedNode(
                        text = text,
                        description = description,
                        hint = hint,
                        resourceId = resourceId,
                        className = className,
                        left = safeBounds.left,
                        top = safeBounds.top,
                        right = safeBounds.right,
                        bottom = safeBounds.bottom,
                        normalizedX = (((safeBounds.left + safeBounds.right) / 2f) *
                            1000f / screenWidth).roundToInt().coerceIn(0, 1000),
                        normalizedY = (((safeBounds.top + safeBounds.bottom) / 2f) *
                            1000f / screenHeight).roundToInt().coerceIn(0, 1000),
                        clickable = effectiveClickable,
                        editable = effectiveEditable,
                        scrollable = ownScrollable,
                        checkable = checkable,
                        checked = checked,
                        enabled = runCatching { node.isEnabled }.getOrDefault(true),
                        focused = runCatching { node.isFocused }.getOrDefault(false),
                        password = password,
                        depth = depth
                    )
                    add(observed)
                }
            }

            val nextClickable = if (ownClickable) Rect(bounds) else clickableAncestor
            val nextEditable = if (ownEditable) Rect(bounds) else editableAncestor
            val childCount = runCatching { node.childCount }.getOrDefault(0).coerceAtMost(MAX_CHILDREN_PER_NODE)
            for (index in 0 until childCount) {
                if (nodes.size >= AccessibilityObservationFormatter.MAX_NODES || visitedNodeCount >= MAX_VISITED_NODES) {
                    truncated = true
                    break
                }
                val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
                try {
                    walk(child, depth + 1, nextClickable, nextEditable)
                } finally {
                    recycle(child)
                }
            }
        }

        private fun add(node: AccessibilityObservedNode) {
            val identity = buildString {
                append(node.text.lowercase())
                append('|')
                append(node.description.lowercase())
                append('|')
                append(node.hint.lowercase())
                append('|')
                append(node.normalizedX / 4)
                append('|')
                append(node.normalizedY / 4)
            }
            val existing = seen[identity]
            if (existing != null) {
                val current = nodes[existing]
                nodes[existing] = current.copy(
                    clickable = current.clickable || node.clickable,
                    editable = current.editable || node.editable,
                    scrollable = current.scrollable || node.scrollable,
                    checkable = current.checkable || node.checkable,
                    checked = current.checked || node.checked,
                    enabled = current.enabled && node.enabled,
                    focused = current.focused || node.focused,
                    password = current.password || node.password
                )
            } else {
                seen[identity] = nodes.size
                nodes.add(node)
            }
        }

        private fun nodeText(
            node: AccessibilityNodeInfo,
            select: (AccessibilityNodeInfo) -> CharSequence?
        ): String = runCatching { select(node)?.toString().orEmpty() }.getOrDefault("")

        private companion object {
            const val MAX_VISITED_NODES = 1_500
            const val MAX_CHILDREN_PER_NODE = 256
            const val MAX_DEPTH = 64
        }
    }

    companion object {
        @Volatile
        private var activeService: DroidanceAccessibilityService? = null
        private const val FOREGROUND_DEBOUNCE_MS = 1_200L

        internal fun activeService(): DroidanceAccessibilityService? = activeService

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            if (!manager.isEnabled) return false
            val expected = ComponentName(context, DroidanceAccessibilityService::class.java)
            return runCatching {
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { info ->
                        val serviceInfo = info.resolveInfo?.serviceInfo
                        serviceInfo?.packageName == expected.packageName &&
                            serviceInfo.name == expected.className
                    }
            }.getOrDefault(false)
        }
    }
}

private fun recycle(node: AccessibilityNodeInfo) {
    @Suppress("DEPRECATION")
    runCatching { node.recycle() }
}
