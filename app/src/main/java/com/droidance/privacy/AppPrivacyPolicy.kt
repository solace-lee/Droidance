// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.privacy

import android.os.Bundle
import com.droidance.memory.MarkdownFileManager
import com.droidance.runtime.RuntimeProcessClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class AppPrivacyMode {
    /** Normal model-visible screenshot and automation behavior. */
    ALLOW,
    /** The app may be launched, but model-visible screen capture is blocked. */
    NO_SCREEN,
    /** Droidance refuses to launch or inspect this app automatically. */
    BLOCK
}

@Serializable
data class AppPrivacyPolicy(
    val packageName: String,
    val appLabel: String = "",
    val mode: AppPrivacyMode = AppPrivacyMode.NO_SCREEN,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    init {
        require(packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
            "App privacy policy package name is invalid"
        }
        require(appLabel.length <= 120) { "App privacy label is too long" }
    }
}

@Singleton
class AppPrivacyPolicyStore @Inject constructor(
    private val fileManager: MarkdownFileManager,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>? = null
) {
    @Serializable
    private data class Document(
        val schemaVersion: Int = 1,
        val policies: List<AppPrivacyPolicy> = emptyList()
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()
    private var document = loadDocument()
    private val _policies = MutableStateFlow(document.policies)

    val policies: StateFlow<List<AppPrivacyPolicy>> get() =
        runtimeClient?.get()?.takeUnless { it.isOwner }?.privacyPolicies ?: _policies.asStateFlow()

    fun ownerPolicies(): List<AppPrivacyPolicy> = synchronized(lock) { document.policies }

    fun policyFor(packageName: String?): AppPrivacyPolicy? = synchronized(lock) {
        val target = packageName?.trim()?.lowercase()?.takeIf(String::isNotBlank) ?: return@synchronized null
        document.policies.firstOrNull { it.packageName.lowercase() == target }
    }

    fun upsert(policy: AppPrivacyPolicy): AppPrivacyPolicy = synchronized(lock) {
        val normalized = policy.copy(
            packageName = policy.packageName.trim(),
            appLabel = policy.appLabel.trim(),
            updatedAtMs = System.currentTimeMillis()
        )
        document = document.copy(
            policies = (document.policies.filterNot {
                it.packageName.equals(normalized.packageName, ignoreCase = true)
            } + normalized).sortedBy(AppPrivacyPolicy::packageName)
        )
        persistLocked()
        normalized
    }

    fun delete(packageName: String): Boolean = synchronized(lock) {
        val next = document.policies.filterNot { it.packageName.equals(packageName, ignoreCase = true) }
        if (next.size == document.policies.size) return@synchronized false
        document = document.copy(policies = next)
        persistLocked()
        true
    }

    fun clearAll(): Int = synchronized(lock) {
        val count = document.policies.size
        if (count == 0) return@synchronized 0
        document = document.copy(policies = emptyList())
        persistLocked()
        count
    }

    private fun loadDocument(): Document = runCatching {
        fileManager.readFile(FILE_PATH)?.let { json.decodeFromString<Document>(it) }
    }.getOrNull() ?: Document()

    private fun persistLocked() {
        fileManager.writeFile(FILE_PATH, json.encodeToString(document))
        _policies.value = document.policies
    }

    private companion object {
        const val FILE_PATH = "privacy/app_policies.json"
    }
}

@Singleton
class AppPrivacyPolicyManager @Inject constructor(
    private val store: AppPrivacyPolicyStore,
    private val runtimeClient: dagger.Lazy<RuntimeProcessClient>
) {
    val policies: StateFlow<List<AppPrivacyPolicy>> get() = store.policies

    private val remote get() = runtimeClient.get().takeUnless { it.isOwner }

    fun upsert(policy: AppPrivacyPolicy): AppPrivacyPolicy {
        remote?.let { client ->
            val response = client.command("privacyAdmin", Bundle().apply {
                putString("operation", "upsert")
                putString("policy", Json.encodeToString(policy))
            })
            return Json.decodeFromString(requireNotNull(response.getString("policy")))
        }
        return store.upsert(policy)
    }

    fun delete(packageName: String): Boolean = remote?.let { client ->
        client.command("privacyAdmin", Bundle().apply {
            putString("operation", "delete")
            putString("package_name", packageName)
        }).getBoolean("result")
    } ?: store.delete(packageName)
}

