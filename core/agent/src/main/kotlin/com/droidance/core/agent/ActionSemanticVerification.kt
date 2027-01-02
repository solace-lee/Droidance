// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class ActionExpectationKind {
    OPEN_APP,
    INPUT_TEXT,
    TAP,
    SCROLL,
    SUBMIT,
    UNKNOWN
}

data class ActionExpectation(
    val kind: ActionExpectationKind,
    val expectedPackage: String? = null,
    val expectedText: String? = null,
    val targetLabel: String? = null,
    val expectChange: Boolean = true,
    val irreversible: Boolean = false
)

data class VerificationObservation(
    val packageName: String?,
    val text: String = "",
    val contentSignature: String = "",
    val observationId: String? = null
)

enum class SemanticVerificationStatus {
    VERIFIED,
    PARTIAL,
    UNCHANGED,
    MISMATCH,
    UNOBSERVABLE
}

enum class RecoveryRisk {
    SAFE_READ,
    SAFE_NAVIGATION,
    REQUIRES_CONFIRMATION
}

data class ActionRecoveryAction(
    val toolName: String,
    val instruction: String,
    val risk: RecoveryRisk
)

data class SemanticVerification(
    val status: SemanticVerificationStatus,
    val expected: ActionExpectation,
    val detail: String,
    val recovery: List<ActionRecoveryAction> = emptyList()
) {
    fun toLine(): String = buildString {
        append("[SEMANTIC_VERIFY] status=").append(status.name)
        append("; action=").append(expected.kind.name)
        append("; detail=").append(detail)
        if (recovery.isNotEmpty()) {
            append("; recovery=").append(recovery.joinToString(" | ") { "${it.toolName}: ${it.instruction}" })
        }
    }
}

object ActionExpectationInferer {
    fun infer(toolName: String, arguments: String, succeeded: Boolean = true): ActionExpectation {
        val root = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
        val rawOp = root?.string("op")?.lowercase()
        return when (toolName) {
            "android_act" -> {
                val pkg = sequenceOf("package", "package_name", "target_package")
                    .mapNotNull { root?.string(it) }
                    .firstOrNull(String::isNotBlank)
                if (rawOp in setOf("open_app", "launch", "start_app", "deep_link") || pkg != null) {
                    ActionExpectation(
                        kind = ActionExpectationKind.OPEN_APP,
                        expectedPackage = pkg,
                        targetLabel = root?.string("app") ?: root?.string("activity"),
                        expectChange = true
                    )
                } else ActionExpectation(ActionExpectationKind.UNKNOWN)
            }
            "screen_act" -> inferScreenAction(root)
            "send_sms", "make_call", "notificationReply" -> ActionExpectation(
                kind = ActionExpectationKind.SUBMIT,
                expectedText = root?.string("text") ?: root?.string("message"),
                irreversible = true
            )
            else -> ActionExpectation(ActionExpectationKind.UNKNOWN)
        }.let { expectation ->
            if (expectation.kind == ActionExpectationKind.SUBMIT && !succeeded) {
                expectation.copy(expectChange = false)
            } else expectation
        }
    }

    private fun inferScreenAction(root: JsonObject?): ActionExpectation {
        if (root == null) return ActionExpectation(ActionExpectationKind.UNKNOWN)
        val actions = (root["actions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val operation = root.string("op")?.lowercase()
            ?: (actions.lastOrNull()?.string("op")?.lowercase())
        val source = actions.lastOrNull() ?: root
        return when (operation) {
            "type_text", "input_text", "set_text" -> ActionExpectation(
                kind = ActionExpectationKind.INPUT_TEXT,
                expectedText = source.string("text") ?: source.string("value") ?: source.string("content")
            )
            "scroll", "swipe", "drag", "path", "batch" -> ActionExpectation(
                kind = ActionExpectationKind.SCROLL,
                targetLabel = source.string("direction")
            )
            "click", "tap", "long_press", "visit", "press_key" -> ActionExpectation(
                kind = ActionExpectationKind.TAP,
                targetLabel = source.string("target") ?: source.string("label") ?: source.string("text"),
                irreversible = source.string("effect_key") != null
            )
            else -> ActionExpectation(ActionExpectationKind.UNKNOWN)
        }
    }

    private fun JsonObject?.string(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull
}

object SemanticActionVerifier {
    fun verify(
        expectation: ActionExpectation,
        before: VerificationObservation?,
        after: VerificationObservation?
    ): SemanticVerification {
        if (expectation.kind == ActionExpectationKind.UNKNOWN) {
            return SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE,
                expectation,
                "action has no semantic expectation"
            )
        }
        if (after == null) {
            return SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE,
                expectation,
                "post-action observation missing",
                recovery = listOf(
                    ActionRecoveryAction("observe_screen", "Capture a fresh observation before continuing.", RecoveryRisk.SAFE_READ)
                )
            )
        }
        return when (expectation.kind) {
            ActionExpectationKind.OPEN_APP -> verifyOpenApp(expectation, after)
            ActionExpectationKind.INPUT_TEXT -> verifyInput(expectation, after)
            ActionExpectationKind.SCROLL, ActionExpectationKind.TAP -> verifyChange(expectation, before, after)
            ActionExpectationKind.SUBMIT -> verifySubmit(expectation, after)
            ActionExpectationKind.UNKNOWN -> SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE, expectation, "action has no semantic expectation"
            )
        }
    }

    private fun verifyOpenApp(
        expectation: ActionExpectation,
        after: VerificationObservation
    ): SemanticVerification {
        val expected = expectation.expectedPackage?.trim().orEmpty()
        if (expected.isBlank()) {
            return SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE,
                expectation,
                "target package was not supplied",
                listOf(ActionRecoveryAction("observe_screen", "Verify the foreground app and page.", RecoveryRisk.SAFE_READ))
            )
        }
        if (after.packageName.equals(expected, ignoreCase = true)) {
            return SemanticVerification(SemanticVerificationStatus.VERIFIED, expectation, "target package is foreground")
        }
        return SemanticVerification(
            SemanticVerificationStatus.MISMATCH,
            expectation,
            "foreground=${after.packageName.orEmpty()}, expected=$expected",
            listOf(
                ActionRecoveryAction(
                    "android_act",
                    "Retry the app launch once with package=$expected, then observe again.",
                    RecoveryRisk.SAFE_NAVIGATION
                )
            )
        )
    }

    private fun verifyInput(
        expectation: ActionExpectation,
        after: VerificationObservation
    ): SemanticVerification {
        val expected = expectation.expectedText?.trim().orEmpty()
        if (expected.isBlank()) {
            return SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE,
                expectation,
                "expected input text missing"
            )
        }
        if (after.text.contains(expected, ignoreCase = true)) {
            return SemanticVerification(SemanticVerificationStatus.VERIFIED, expectation, "input text is visible after action")
        }
        return SemanticVerification(
            SemanticVerificationStatus.MISMATCH,
            expectation,
            "expected input text was not read back",
            listOf(
                ActionRecoveryAction(
                    "observe_screen",
                    "Re-read the focused field before retrying; do not duplicate text.",
                    RecoveryRisk.SAFE_READ
                )
            )
        )
    }

    private fun verifyChange(
        expectation: ActionExpectation,
        before: VerificationObservation?,
        after: VerificationObservation
    ): SemanticVerification {
        if (before == null) {
            return SemanticVerification(
                SemanticVerificationStatus.UNOBSERVABLE,
                expectation,
                "pre-action observation missing",
                listOf(ActionRecoveryAction("observe_screen", "Capture a fresh observation to verify the action.", RecoveryRisk.SAFE_READ))
            )
        }
        val packageChanged = before.packageName != null && after.packageName != null &&
            !before.packageName.equals(after.packageName, ignoreCase = true)
        val signatureChanged = before.contentSignature.isNotBlank() &&
            after.contentSignature.isNotBlank() && before.contentSignature != after.contentSignature
        val textChanged = before.text != after.text
        if (packageChanged || signatureChanged || textChanged) {
            return SemanticVerification(
                SemanticVerificationStatus.VERIFIED,
                expectation,
                when {
                    packageChanged -> "foreground context changed"
                    signatureChanged -> "screen signature changed"
                    else -> "visible text changed"
                }
            )
        }
        val recovery = if (expectation.irreversible) {
            listOf(
                ActionRecoveryAction(
                    "ask_human",
                    "The irreversible action may already have been delivered. Inspect the screen and confirm before repeating.",
                    RecoveryRisk.REQUIRES_CONFIRMATION
                )
            )
        } else {
            listOf(
                ActionRecoveryAction(
                    "observe_screen",
                    "Take a fresh observation and re-ground the target before one bounded retry.",
                    RecoveryRisk.SAFE_READ
                )
            )
        }
        return SemanticVerification(
            SemanticVerificationStatus.UNCHANGED,
            expectation,
            "no observable foreground, text, or visual change",
            recovery
        )
    }

    private fun verifySubmit(
        expectation: ActionExpectation,
        after: VerificationObservation
    ): SemanticVerification = SemanticVerification(
        SemanticVerificationStatus.VERIFIED,
        expectation,
        "submit operation returned an accepted receipt; post-state requires independent confirmation",
        emptyList()
    )
}
