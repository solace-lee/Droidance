// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.remote

import kotlinx.serialization.Serializable

@Serializable
data class RemoteWorkerConfig(
    val id: String = "",
    val name: String = "",
    val endpoint: String = "",
    val token: String = "",
    val enabled: Boolean = true,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class RemoteTaskSnapshot(
    val jobId: String,
    val status: String,
    val result: String = "",
    val artifacts: List<String> = emptyList(),
    val approvalPrompt: String? = null,
    val error: String? = null
)

object RemoteTaskProtocol {
    const val STATUS_QUEUED = "queued"
    const val STATUS_RUNNING = "running"
    const val STATUS_WAITING_APPROVAL = "waiting_approval"
    const val STATUS_COMPLETED = "completed"
    const val STATUS_FAILED = "failed"
    const val STATUS_CANCELLED = "cancelled"
    const val STATUS_UNKNOWN = "unknown"

    fun normalizedStatus(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        return when (value) {
            STATUS_QUEUED, STATUS_RUNNING, STATUS_WAITING_APPROVAL,
            STATUS_COMPLETED, STATUS_FAILED, STATUS_CANCELLED -> value
            "error" -> STATUS_FAILED
            "canceled" -> STATUS_CANCELLED
            "waiting", "needs_approval", "pending_approval" -> STATUS_WAITING_APPROVAL
            "done", "succeeded", "success" -> STATUS_COMPLETED
            else -> value.ifBlank { STATUS_UNKNOWN }
        }
    }

    fun redactEndpoint(endpoint: String): String {
        val trimmed = endpoint.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return trimmed.take(200)
        val afterScheme = trimmed.substring(schemeEnd + 3)
        val slash = afterScheme.indexOf('/')
        val authority = if (slash < 0) afterScheme else afterScheme.substring(0, slash)
        val path = if (slash < 0) "" else afterScheme.substring(slash)
        val host = authority.substringAfterLast('@')
        return (trimmed.substring(0, schemeEnd + 3) + host + path).take(240)
    }
}
