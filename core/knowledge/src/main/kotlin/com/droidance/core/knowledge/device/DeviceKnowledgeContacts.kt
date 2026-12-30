// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.knowledge.device

import java.security.MessageDigest

data class ContactKnowledgeRow(
    val contactId: String,
    val displayName: String,
    val number: String,
    val label: String? = null
)

/** Projects Android phone rows into stable, locally searchable Workbench knowledge records. */
object DeviceKnowledgeContacts {
    const val SOURCE_REF = "android:contacts"
    const val PACKAGE_NAME = "com.android.contacts"

    private data class ContactGroup(
        val contactId: String,
        val displayName: String,
        val phones: LinkedHashSet<String>
    )

    fun build(
        rows: List<ContactKnowledgeRow>,
        deviceFingerprint: String?,
        existing: Map<String, DeviceKnowledgeRecord> = emptyMap(),
        nowMs: Long
    ): List<DeviceKnowledgeRecord> {
        val groups = linkedMapOf<String, ContactGroup>()
        rows.forEach { row ->
            val name = row.displayName.trim()
            val number = row.number.trim()
            if (name.isBlank() || number.isBlank()) return@forEach
            val contactKey = row.contactId.trim().takeIf(String::isNotBlank)
                ?: sha256("$name\u0000$number").take(16)
            val group = groups.getOrPut(contactKey) {
                ContactGroup(contactKey, name, linkedSetOf())
            }
            val phoneLabel = row.label?.trim()?.takeIf(String::isNotBlank) ?: "\u7535\u8bdd"
            group.phones += "$phoneLabel：$number"
        }
        return groups.values.map { group ->
            val id = "contact-${sha256(group.contactId).take(16)}"
            val prior = existing[id]
            DeviceKnowledgeRecord(
                id = id,
                kind = DeviceKnowledgeKind.CONTACT,
                title = group.displayName,
                summary = "\u624b\u673a\u8054\u7cfb\u4eba\uff1a${group.displayName}",
                packageName = PACKAGE_NAME,
                screenKey = "contact:${group.contactId}",
                facts = group.phones.take(12).toList(),
                tags = listOf(group.displayName.lowercase(), "\u8054\u7cfb\u4eba", "contacts"),
                deviceFingerprint = deviceFingerprint ?: prior?.deviceFingerprint,
                confidence = 0.98,
                status = DeviceKnowledgeStatus.VERIFIED,
                successCount = prior?.successCount ?: 0,
                failureCount = prior?.failureCount ?: 0,
                sourceRefs = (prior?.sourceRefs.orEmpty() + SOURCE_REF).distinct(),
                sourceTurnId = prior?.sourceTurnId,
                sourceThreadId = prior?.sourceThreadId,
                createdAtMs = prior?.createdAtMs?.takeIf { it > 0L } ?: nowMs,
                updatedAtMs = nowMs,
                lastUsedAtMs = prior?.lastUsedAtMs,
                lastVerifiedAtMs = nowMs,
                reviewedAtMs = nowMs
            )
        }
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
