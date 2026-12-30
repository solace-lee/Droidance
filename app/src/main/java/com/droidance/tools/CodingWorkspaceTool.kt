// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools

import com.droidance.coding.CodingWorkspaceService
import com.droidance.core.agent.coding.CodingDiffResult
import com.droidance.core.agent.coding.CodingVersionConflictException
import com.droidance.core.agent.coding.CodingWorkspaceException
import com.droidance.core.agent.event.ToolExecutionResult
import com.droidance.core.agent.tools.Tool
import com.droidance.core.agent.tools.ToolCategory
import com.droidance.core.agent.tools.ToolProtocolResult
import com.droidance.core.agent.tools.ToolTier
import com.droidance.core.model.llm.models.ToolDefinition
import com.droidance.core.model.llm.models.ToolParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class CodingWorkspaceTool(
    private val service: CodingWorkspaceService,
    private val description: () -> String
) : Tool {
    override val name = "code"
    override val tier = ToolTier.CORE
    override val category = ToolCategory.FILE
    override val definition: ToolDefinition get() = ToolDefinition(
        name = name,
        description = description(),
        parameters = linkedMapOf(
            "op" to ToolParameter(
                "string",
                "Persistent coding workspace operation.",
                true,
                enumValues = listOf(
                    "list_projects", "create_project", "select_project", "list", "read",
                    "write", "edit", "delete", "move", "search", "diff", "snapshot",
                    "history", "restore"
                )
            ),
            "project_id" to ToolParameter("string", "Project id. Omit to use the active project.", false),
            "name" to ToolParameter("string", "New project name.", false),
            "path" to ToolParameter("string", "Project-relative file path.", false),
            "from_path" to ToolParameter("string", "Source path for move.", false),
            "to_path" to ToolParameter("string", "Destination path for move.", false),
            "content" to ToolParameter("string", "Complete UTF-8 file content for write.", false),
            "old_text" to ToolParameter("string", "Exact text occurring once in the current file.", false),
            "new_text" to ToolParameter("string", "Replacement text for edit.", false),
            "expected_sha256" to ToolParameter(
                "string",
                "Version precondition copied from the latest read/list result. Required for edit, delete and move.",
                false
            ),
            "overwrite" to ToolParameter("boolean", "Allow move to replace an existing destination file.", false),
            "query" to ToolParameter("string", "Literal text to search.", false),
            "case_sensitive" to ToolParameter("boolean", "Use case-sensitive search; default false.", false),
            "revision_id" to ToolParameter("string", "Snapshot revision for diff or restore.", false),
            "message" to ToolParameter("string", "Snapshot description.", false),
            "offset" to ToolParameter("integer", "UTF-16 read offset.", false),
            "max_chars" to ToolParameter("integer", "Maximum returned characters.", false)
        )
    )

    override suspend fun execute(arguments: String): ToolExecutionResult {
        val args = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return ToolProtocolResult.invalidArguments()
        return try {
            val op = requiredString(args, "op")
            var mutated = false
            val output: kotlinx.serialization.json.JsonElement = when (op) {
                "list_projects" -> {
                    val state = service.workspace.state()
                    buildJsonObject {
                        put("projects", Json.encodeToJsonElement(state.projects))
                        state.activeProjectId?.let { put("active_project_id", it) } ?: put("active_project_id", JsonNull)
                    }
                }
                "create_project" -> {
                    val project = service.workspace.createProject(requiredString(args, "name"))
                    mutated = true
                    Json.encodeToJsonElement(project)
                }
                "select_project" -> {
                    val project = service.workspace.selectProject(requiredString(args, "project_id"))
                    mutated = true
                    Json.encodeToJsonElement(project)
                }
                "list" -> {
                    val projectId = optionalString(args, "project_id")
                    val files = service.workspace.listFiles(projectId)
                    val active = service.workspace.state().activeProjectId
                    buildJsonObject {
                        if (active != null) put("active_project_id", active)
                        else put("active_project_id", JsonNull)
                        put("files", Json.encodeToJsonElement(files))
                    }
                }
                "read" -> {
                    val result = service.workspace.readFile(
                        projectId = optionalString(args, "project_id"),
                        path = requiredString(args, "path"),
                        offset = intArg(args, "offset") ?: 0,
                        maxChars = intArg(args, "max_chars") ?: 12_000
                    )
                    Json.encodeToJsonElement(result)
                }
                "write" -> {
                    val result = service.workspace.writeFile(
                        projectId = optionalString(args, "project_id"),
                        path = requiredString(args, "path"),
                        text = requiredString(args, "content", allowBlank = true),
                        expectedSha256 = optionalString(args, "expected_sha256")
                    )
                    mutated = result.changed
                    Json.encodeToJsonElement(result)
                }
                "edit" -> {
                    val result = service.workspace.editFile(
                        projectId = optionalString(args, "project_id"),
                        path = requiredString(args, "path"),
                        oldText = requiredString(args, "old_text"),
                        newText = requiredString(args, "new_text", allowBlank = true),
                        expectedSha256 = requiredString(args, "expected_sha256")
                    )
                    mutated = result.changed
                    Json.encodeToJsonElement(result)
                }
                "delete" -> {
                    val result = service.workspace.deleteFile(
                        projectId = optionalString(args, "project_id"),
                        path = requiredString(args, "path"),
                        expectedSha256 = requiredString(args, "expected_sha256")
                    )
                    mutated = true
                    Json.encodeToJsonElement(result)
                }
                "move" -> {
                    val result = service.workspace.moveFile(
                        projectId = optionalString(args, "project_id"),
                        fromPath = requiredString(args, "from_path"),
                        toPath = requiredString(args, "to_path"),
                        expectedSha256 = requiredString(args, "expected_sha256"),
                        overwrite = optionalBoolean(args, "overwrite") ?: false
                    )
                    mutated = result.changed
                    Json.encodeToJsonElement(result)
                }
                "search" -> {
                    val hits = service.workspace.search(
                        projectId = optionalString(args, "project_id"),
                        query = requiredString(args, "query"),
                        caseSensitive = optionalBoolean(args, "case_sensitive") ?: false,
                        maxResults = intArg(args, "max_chars") ?: 50
                    )
                    Json.encodeToJsonElement(hits)
                }
                "diff" -> {
                    val diff = service.workspace.diff(
                        projectId = optionalString(args, "project_id"),
                        revisionId = optionalString(args, "revision_id")
                    )
                    val limit = (intArg(args, "max_chars") ?: 20_000).coerceIn(2_000, 60_000)
                    diff.asJson(limit)
                }
                "snapshot" -> {
                    val revision = service.workspace.snapshot(
                        projectId = optionalString(args, "project_id"),
                        message = requiredString(args, "message")
                    )
                    mutated = true
                    Json.encodeToJsonElement(revision)
                }
                "history" -> {
                    val history = service.workspace.history(optionalString(args, "project_id"))
                    Json.encodeToJsonElement(history)
                }
                "restore" -> {
                    val count = service.workspace.restoreRevision(
                        projectId = optionalString(args, "project_id"),
                        revisionId = requiredString(args, "revision_id")
                    )
                    mutated = true
                    buildJsonObject { put("restored_files", count) }
                }
                else -> return ToolProtocolResult.invalidArgument("op", "unsupported_operation", op)
            }
            ToolProtocolResult.success(output.toString()).copy(stateChanged = mutated)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: CodingVersionConflictException) {
            ToolProtocolResult.notExecuted(
                code = error.code,
                retryable = true,
                details = buildJsonObject {
                    error.currentSha256?.let { put("current_sha256", it) }
                        ?: put("current_sha256", JsonNull)
                    put("hint", "Read the current file and retry with its latest sha256.")
                }
            )
        } catch (error: CodingWorkspaceException) {
            ToolProtocolResult.notExecuted(
                code = error.code,
                retryable = error.code in RETRYABLE_CODES,
                details = buildJsonObject { put("message", error.message.orEmpty().take(300)) }
            )
        } catch (error: MissingCodeArgument) {
            ToolProtocolResult.missingArgument(error.parameter)
        } catch (error: IllegalArgumentException) {
            ToolProtocolResult.invalidArgument("arguments", error.message.orEmpty().take(160))
        }
    }

    private fun CodingDiffResult.asJson(maxChars: Int): JsonObject = buildJsonObject {
        if (baseRevisionId != null) put("base_revision_id", baseRevisionId)
        else put("base_revision_id", JsonNull)
        put("changes", Json.encodeToJsonElement(changes))
        put("patch", patch.take(maxChars))
        put("truncated", truncated || patch.length > maxChars)
    }

    private fun requiredString(args: JsonObject, key: String, allowBlank: Boolean = false): String {
        val value = optionalString(args, key)
        if (value == null || (!allowBlank && value.isBlank())) throw MissingCodeArgument(key)
        return value
    }

    private fun optionalString(args: JsonObject, key: String): String? {
        val value = args[key] ?: return null
        if (value !is JsonPrimitive || !value.isString) {
            throw IllegalArgumentException("$key must be a string")
        }
        return value.contentOrNull
    }

    private fun intArg(args: JsonObject, key: String): Int? {
        val value = args[key] ?: return null
        return (value as? JsonPrimitive)?.intOrNull
            ?: throw IllegalArgumentException("$key must be an integer")
    }

    private fun optionalBoolean(args: JsonObject, key: String): Boolean? {
        val value = args[key] ?: return null
        return (value as? JsonPrimitive)?.booleanOrNull
            ?: throw IllegalArgumentException("$key must be a boolean")
    }

    private class MissingCodeArgument(val parameter: String) : IllegalArgumentException()

    private companion object {
        val RETRYABLE_CODES = setOf(
            "CODING_VERSION_CONFLICT",
            "CODING_FILE_NOT_FOUND",
            "CODING_TARGET_EXISTS",
            "CODING_EDIT_NOT_FOUND"
        )
    }
}
