// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.safety

/** Stable capability identifiers used by policy, confirmations, and audit presentation. */
enum class ToolCapability {
    SCREEN_READ,
    DEVICE_CONTROL,
    WORKSPACE,
    KNOWLEDGE,
    COMPLETION,
    SHELL,
    CODE_EXECUTION,
    AUTOMATION,
    PERSONAL_DATA,
    EXTERNAL_COMMUNICATION,
    SYSTEM_SETTINGS,
    NETWORK,
    FILESYSTEM
}

/** How long a user approval remains valid. Grants are always scoped to one task turn. */
enum class ToolApprovalScope {
    ONCE,
    TASK
}

enum class ToolApprovalDecision {
    DENY,
    ALLOW_ONCE,
    ALLOW_FOR_TASK
}
