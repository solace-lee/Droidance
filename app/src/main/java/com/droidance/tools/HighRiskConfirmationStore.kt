// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.core.agent.UserInteractionState
import com.droidance.core.agent.event.TurnEventScope
import com.droidance.core.agent.safety.ToolApprovalDecision
import com.droidance.core.agent.safety.ToolApprovalScope
import com.droidance.core.agent.safety.ToolCapability
import java.util.concurrent.TimeUnit

/**
 * Confirmation identity is bound to the exact turn, call, and payload. A task-scoped grant
 * is valid only for the same task turn and capability, and is cleared when the turn changes.
 */
internal class HighRiskConfirmationStore(
    private val nowMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
    private val windowMs: Long = 60_000L
) {
    data class PendingConfirmation(
        val callId: String,
        val capability: ToolCapability,
        val approvalScope: ToolApprovalScope,
        val actionSummary: String,
        val reason: String,
        val irreversible: Boolean
    )

    private data class Request(
        val callId: String,
        val actionKey: String,
        val capability: ToolCapability,
        val approvalScope: ToolApprovalScope,
        val actionSummary: String,
        val reason: String,
        val irreversible: Boolean,
        val grantKey: String,
        val expiresAtMs: Long,
        val approved: Boolean = false
    )

    private val pending = mutableMapOf<TurnEventScope, Request>()
    private val declined = mutableMapOf<TurnEventScope, MutableMap<String, UserInteractionState>>()
    private val grants = mutableMapOf<TurnEventScope, MutableSet<String>>()

    @Synchronized
    fun consumeOrRequest(
        scope: TurnEventScope,
        callId: String,
        actionKey: String,
        capability: ToolCapability,
        approvalScope: ToolApprovalScope,
        actionSummary: String,
        reason: String,
        irreversible: Boolean,
        grantKey: String = capability.name
    ): UserInteractionState {
        declined[scope]?.get(actionKey)?.let { return it }
        if (approvalScope == ToolApprovalScope.TASK && !irreversible &&
            grantKey in grants[scope].orEmpty()
        ) {
            return UserInteractionState.RESOLVED
        }

        val request = pending[scope]
        if (request?.callId == callId && request.actionKey == actionKey) {
            if (nowMs() >= request.expiresAtMs) {
                pending.remove(scope)
                declined.getOrPut(scope, ::mutableMapOf)[actionKey] = UserInteractionState.EXPIRED
                return UserInteractionState.EXPIRED
            }
            if (!request.approved) return UserInteractionState.PENDING
            pending.remove(scope)
            return UserInteractionState.RESOLVED
        }
        pending[scope] = Request(
            callId = callId,
            actionKey = actionKey,
            capability = capability,
            approvalScope = approvalScope,
            actionSummary = actionSummary,
            reason = reason,
            irreversible = irreversible,
            grantKey = grantKey,
            expiresAtMs = nowMs() + windowMs
        )
        return UserInteractionState.PENDING
    }

    @Synchronized
    fun remainingMs(scope: TurnEventScope, callId: String): Long? =
        pending[scope]?.takeIf { it.callId == callId && !it.approved }
            ?.let { (it.expiresAtMs - nowMs()).coerceAtLeast(0L) }

    @Synchronized
    fun pendingConfirmation(
        scope: TurnEventScope,
        callId: String?,
        actionKey: String
    ): PendingConfirmation? = pending[scope]
        ?.takeIf { request ->
            request.actionKey == actionKey &&
                (callId.isNullOrBlank() || request.callId == callId) &&
                !request.approved
        }
        ?.let { request ->
            PendingConfirmation(
                callId = request.callId,
                capability = request.capability,
                approvalScope = request.approvalScope,
                actionSummary = request.actionSummary,
                reason = request.reason,
                irreversible = request.irreversible
            )
        }

    @Synchronized
    fun respond(
        scope: TurnEventScope,
        callId: String,
        decision: ToolApprovalDecision?
    ): UserInteractionState? {
        val request = pending[scope]?.takeIf { it.callId == callId && !it.approved } ?: return null
        if (decision == null || nowMs() >= request.expiresAtMs) {
            pending.remove(scope)
            declined.getOrPut(scope, ::mutableMapOf)[request.actionKey] = UserInteractionState.EXPIRED
            return UserInteractionState.EXPIRED
        }
        return when (decision) {
            ToolApprovalDecision.DENY -> {
                pending.remove(scope)
                declined.getOrPut(scope, ::mutableMapOf)[request.actionKey] = UserInteractionState.DENIED
                UserInteractionState.DENIED
            }
            ToolApprovalDecision.ALLOW_ONCE -> {
                pending[scope] = request.copy(approved = true)
                UserInteractionState.RESOLVED
            }
            ToolApprovalDecision.ALLOW_FOR_TASK -> {
                pending.remove(scope)
                if (request.approvalScope == ToolApprovalScope.TASK && !request.irreversible) {
                    grants.getOrPut(scope, ::mutableSetOf).add(request.grantKey)
                } else {
                    // An irreversible action can never create a reusable grant. Fail closed by
                    // treating an unexpected task request as a one-action approval.
                    pending[scope] = request.copy(approved = true)
                }
                UserInteractionState.RESOLVED
            }
        }
    }

    @Synchronized
    fun revoke(scope: TurnEventScope) {
        pending.remove(scope)
        declined.remove(scope)
        grants.remove(scope)
    }
}
