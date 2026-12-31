// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voicecontacts

import android.content.Context
import android.os.Bundle
import com.droidance.runtime.RuntimeProcessClient
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Private on-device contact lexicon. The resident runtime process owns the authoritative file;
 * the UI process routes reads and writes through [RuntimeProcessClient].
 */
@Singleton
class LocalVoiceContactRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val runtimeClient: Lazy<RuntimeProcessClient>? = null
) {
    private val directory = File(context.filesDir, "voice_contacts")
    private val lexiconFile = File(directory, "lexicon.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(loadStateFromDisk())
    val state: StateFlow<VoiceContactLexiconState> = _state.asStateFlow()
    private val remote
        get() = runtimeClient?.get()?.takeIf {
            !it.isOwner && it.managedStorageEnabled
        }

    @Volatile
    private var cachedIndex: Pair<VoiceContactLexiconState, VoiceContactLexiconIndex>? = null

    fun index(): VoiceContactLexiconIndex {
        val current = _state.value
        cachedIndex?.takeIf { it.first === current }?.let { return it.second }
        val built = VoiceContactLexiconIndex.build(current)
        cachedIndex = current to built
        return built
    }

    fun resolve(query: String, limit: Int = 5): VoiceContactResolution =
        index().resolve(query, limit)

    fun resolveForPrompt(query: String): String =
        VoiceContactPrompt.render(index().resolve(query, limit = 4, conservative = true))

    suspend fun refresh() = mutex.withLock {
        remote?.let { client ->
            val response = withContext(Dispatchers.IO) {
                client.command("voiceContacts", Bundle().apply {
                    putString("operation", "snapshot")
                }, "snapshot")
            }
            applyRemoteState(response)
            return@withLock
        }
        withContext(Dispatchers.IO) {
            _state.value = loadStateFromDisk()
        }
    }

    suspend fun importContent(
        content: String,
        mode: VoiceContactImportMode,
        nowMs: Long = System.currentTimeMillis()
    ): VoiceContactLexiconState = mutex.withLock {
        remote?.let { client ->
            val response = withContext(Dispatchers.IO) {
                client.command("voiceContacts", Bundle().apply {
                    putString("operation", "import")
                    putString("content", content)
                    putString("mode", mode.name)
                }, "import")
            }
            return@withLock applyRemoteState(response)
        }
        withContext(Dispatchers.IO) {
            val parsed = VoiceContactDictionary.parse(content)
            val next = VoiceContactLexiconReducer.import(_state.value, parsed, mode, nowMs)
            persist(next)
            next
        }
    }

    suspend fun recordCorrection(
        contactId: String,
        alias: String,
        nowMs: Long = System.currentTimeMillis()
    ): VoiceContactCorrection? = mutex.withLock {
        remote?.let { client ->
            val response = withContext(Dispatchers.IO) {
                client.command("voiceContacts", Bundle().apply {
                    putString("operation", "record_correction")
                    putString("contact_id", contactId)
                    putString("alias", alias)
                    putLong("now_ms", nowMs)
                }, "record_correction")
            }
            applyRemoteState(response)
            val normalizedAlias = VoiceContactText.normalizeText(alias)
            return@withLock _state.value.corrections.firstOrNull {
                it.contactId == contactId &&
                    VoiceContactText.normalizeText(it.alias) == normalizedAlias
            }
        }
        withContext(Dispatchers.IO) {
            val result = VoiceContactLexiconReducer.recordCorrection(
                _state.value,
                contactId,
                alias,
                nowMs
            ) ?: return@withContext null
            persist(result.first)
            result.second
        }
    }

    suspend fun clear() = mutex.withLock {
        remote?.let { client ->
            val response = withContext(Dispatchers.IO) {
                client.command("voiceContacts", Bundle().apply {
                    putString("operation", "clear")
                }, "clear")
            }
            applyRemoteState(response)
            return@withLock
        }
        withContext(Dispatchers.IO) {
            if (_state.value.contacts.isNotEmpty() || _state.value.corrections.isNotEmpty()) {
                persist(VoiceContactLexiconReducer.clear())
            }
        }
    }

    internal fun exportJson(): String = json.encodeToString(_state.value)

    private fun applyRemoteState(response: Bundle): VoiceContactLexiconState {
        val content = requireNotNull(response.getString("state"))
        val decoded = VoiceContactDictionary.decodeState(content)
        _state.value = decoded
        cachedIndex = null
        return decoded
    }

    private fun persist(next: VoiceContactLexiconState) {
        directory.mkdirs()
        val encoded = json.encodeToString(next)
        val temporary = File(directory, "${lexiconFile.name}.tmp")
        temporary.writeText(encoded, Charsets.UTF_8)
        if (!temporary.renameTo(lexiconFile)) {
            lexiconFile.writeText(encoded, Charsets.UTF_8)
            temporary.delete()
        }
        _state.value = next
        cachedIndex = null
    }

    private fun loadStateFromDisk(): VoiceContactLexiconState {
        if (!lexiconFile.isFile) return VoiceContactLexiconState()
        return runCatching {
            VoiceContactDictionary.decodeState(lexiconFile.readText(Charsets.UTF_8))
        }.getOrElse { VoiceContactLexiconState() }
    }
}

private fun RuntimeProcessClient.command(
    operation: String,
    arguments: Bundle,
    context: String
): Bundle = try {
    command(operation, arguments)
} catch (error: Exception) {
    throw IllegalStateException("VOICE_CONTACTS_$context".uppercase(), error)
}
