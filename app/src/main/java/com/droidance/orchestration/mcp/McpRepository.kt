// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.orchestration.mcp

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Singleton
class McpRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val client: McpClient
) {
    private val directory = File(context.filesDir, "orchestration")
    private val registryFile = File(directory, "mcp_registry.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<McpRegistryState> = _state.asStateFlow()

    fun newServerId(): String = "mcp-${UUID.randomUUID().toString().replace("-", "").take(10)}"

    suspend fun saveServer(server: McpServerRecord): McpServerRecord = mutex.withLock {
        withContext(Dispatchers.IO) {
            val next = McpRegistryReducer.upsertServer(_state.value, server, System.currentTimeMillis())
            persist(next)
            next.servers.first { it.id == server.id }
        }
    }

    suspend fun deleteServer(serverId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(McpRegistryReducer.deleteServer(_state.value, serverId))
        }
    }

    suspend fun updateToolApprovalMode(
        serverId: String,
        toolName: String,
        mode: McpToolApprovalMode
    ) = mutex.withLock {
        withContext(Dispatchers.IO) {
            persist(
                McpRegistryReducer.updateToolApprovalMode(
                    _state.value,
                    serverId,
                    toolName,
                    mode
                )
            )
        }
    }

    suspend fun discoverTools(serverId: String): List<McpToolRecord> {
        val server = _state.value.servers.firstOrNull { it.id == serverId }
            ?: throw McpException("MCP server not found", "MCP_SERVER_NOT_FOUND")
        if (!server.enabled) throw McpException("MCP server is disabled", "MCP_SERVER_DISABLED")
        return try {
            val discovered = client.listTools(server)
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val next = McpRegistryReducer.applyDiscovery(
                        _state.value,
                        server.id,
                        discovered.tools.map { it.copy(discoveredAtMs = now) },
                        now
                    )
                    persist(next)
                    next.tools.filter { it.serverId == server.id }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            val message = error.message?.take(300) ?: error.javaClass.simpleName
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    val next = McpRegistryReducer.applyFailure(
                        _state.value,
                        server.id,
                        message,
                        System.currentTimeMillis()
                    )
                    persist(next)
                }
            }
            throw error
        }
    }

    suspend fun cachedTools(serverId: String? = null): List<McpToolRecord> =
        _state.value.tools.filter { serverId == null || it.serverId == serverId }

    suspend fun callTool(
        serverId: String,
        toolName: String,
        arguments: JsonObject
    ): McpCallOutput {
        val server = _state.value.servers.firstOrNull { it.id == serverId }
            ?: throw McpException("MCP server not found", "MCP_SERVER_NOT_FOUND")
        if (!server.enabled) throw McpException("MCP server is disabled", "MCP_SERVER_DISABLED")
        if (_state.value.tools.none { it.serverId == serverId && it.name == toolName }) {
            discoverTools(serverId)
        }
        if (_state.value.tools.none { it.serverId == serverId && it.name == toolName }) {
            throw McpException("MCP tool is not advertised by the server", "MCP_TOOL_NOT_FOUND")
        }
        return try {
            val result = client.callTool(server, toolName, arguments)
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    val current = _state.value
                    persist(
                        McpRegistryReducer.applyDiscovery(
                            current,
                            serverId,
                            current.tools.filter { it.serverId == serverId },
                            System.currentTimeMillis()
                        )
                    )
                }
            }
            result
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            mutex.withLock {
                withContext(Dispatchers.IO) {
                    persist(
                        McpRegistryReducer.applyFailure(
                            _state.value,
                            serverId,
                            error.message.orEmpty().take(300),
                            System.currentTimeMillis()
                        )
                    )
                }
            }
            throw error
        }
    }

    private fun loadState(): McpRegistryState {
        if (!registryFile.isFile) return McpRegistryState()
        return runCatching { json.decodeFromString<McpRegistryState>(registryFile.readText()) }
            .getOrElse { McpRegistryState() }
    }

    private fun persist(next: McpRegistryState) {
        directory.mkdirs()
        val temporary = File(directory, ".${registryFile.name}.${UUID.randomUUID()}.tmp")
        Files.write(temporary.toPath(), json.encodeToString(next).toByteArray(Charsets.UTF_8))
        try {
            Files.move(
                temporary.toPath(),
                registryFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                temporary.toPath(),
                registryFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        _state.value = next
    }
}
