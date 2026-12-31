// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.agent.FloatingAssistantCoordinator
import com.droidance.agent.FloatingAssistantMode
import com.droidance.core.agent.device.ExecutionSpace
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.device.ExecutionContextStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Controls Droidance's own persistent assistant overlay. The overlay is rendered by the
 * presentation process through the existing shell control-surface channel, so no system
 * freeform-window capability or overlay permission is required.
 */
@Singleton
class FloatingAssistantWindowService @Inject constructor(
    private val coordinator: FloatingAssistantCoordinator,
    private val executionContextStore: ExecutionContextStore
) {
    suspend fun control(arguments: String): ToolExecutionResult {
        val input = runCatching { Json.parseToJsonElement(arguments).jsonObject }
            .getOrElse { return ToolProtocolResult.invalidArguments() }
        val unsupported = input.keys - ALLOWED_FIELDS
        if (unsupported.isNotEmpty()) {
            return ToolProtocolResult.notExecuted(
                "ARGUMENT_SCHEMA_MISMATCH",
                true,
                buildJsonObject {
                    put("issue", JsonPrimitive("unsupported_window_parameters"))
                    put("unsupported_fields", JsonPrimitive(unsupported.sorted().joinToString(",")))
                    put("allowed_fields", JsonPrimitive(ALLOWED_FIELDS.sorted().joinToString(",")))
                }
            )
        }
        val state = (input["state"] as? JsonPrimitive)?.contentOrNull
            ?.trim()
            ?.lowercase()
            ?: return ToolProtocolResult.missingArgument("state")
        val mode = when (state) {
            "floating" -> FloatingAssistantMode.FLOATING
            "hidden" -> FloatingAssistantMode.HIDDEN
            else -> return ToolProtocolResult.invalidArgument(
                "state",
                "expected_floating_or_hidden",
                state
            )
        }
        if (mode == FloatingAssistantMode.FLOATING) {
            val execution = executionContextStore.current()
                ?: return ToolProtocolResult.notExecuted(
                    "EXECUTION_CONTEXT_MISSING",
                    true,
                    buildJsonObject {
                        put("reason", JsonPrimitive("No active execution display is bound to this task."))
                    }
                )
            if (execution.space != ExecutionSpace.MAIN_SCREEN) {
                return ToolProtocolResult.notExecuted(
                    "MAIN_SCREEN_REQUIRED",
                    true,
                    buildJsonObject {
                        put("execution_space", JsonPrimitive(execution.space.name))
                        put("required_space", JsonPrimitive(ExecutionSpace.MAIN_SCREEN.name))
                        put(
                            "reason",
                            JsonPrimitive(
                                "A floating assistant that operates the visible phone must run on the physical main screen."
                            )
                        )
                    }
                )
            }
        }

        val requested = coordinator.request(mode)
        val settled = coordinator.awaitApplied(requested, ACK_TIMEOUT_MS)
            ?: return ToolProtocolResult.failed(
                "FLOATING_ASSISTANT_TIMEOUT",
                true,
                buildJsonObject {
                    put("mode", JsonPrimitive(mode.name))
                    put("revision", JsonPrimitive(requested.revision))
                    put(
                        "reason",
                        JsonPrimitive(
                            "Droidance's presentation process did not acknowledge the floating-window request. " +
                                "Ensure the app is installed and its runtime bridge is connected."
                        )
                    )
                }
            )
        if (mode == FloatingAssistantMode.FLOATING && (!settled.windowVisible || settled.error.isNotBlank())) {
            return ToolProtocolResult.failed(
                "FLOATING_ASSISTANT_UNAVAILABLE",
                true,
                buildJsonObject {
                    put("mode", JsonPrimitive(mode.name))
                    put("window_visible", JsonPrimitive(settled.windowVisible))
                    put("detail", JsonPrimitive(settled.error.ifBlank { "The floating assistant did not become visible." }))
                }
            )
        }

        val visible = mode == FloatingAssistantMode.FLOATING && settled.windowVisible
        val payload = buildJsonObject {
            put("mode", JsonPrimitive(mode.name.lowercase()))
            put("window_visible", JsonPrimitive(visible))
            put("revision", JsonPrimitive(settled.revision))
            put("control_surface", JsonPrimitive("shell_control_island"))
            put(
                "instruction",
                JsonPrimitive(
                    if (visible) {
                        "Droidance is now a persistent interactive floating window over other apps."
                    } else {
                        "The floating-window request is cleared. Any active task control remains until the task ends."
                    }
                )
            )
        }
        return ToolProtocolResult.success(payload.toString())
    }

    private companion object {
        const val ACK_TIMEOUT_MS = 5_000L
        val ALLOWED_FIELDS = setOf("state", "action_title", "expect_screen_change")
    }
}
