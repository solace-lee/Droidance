// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.core.agent.coding

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CodingProject(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
data class CodingRevisionFile(
    val path: String,
    val blobHash: String,
    val sizeBytes: Long
)

@Serializable
data class CodingRevision(
    val id: String,
    val projectId: String,
    val sequence: Int,
    val message: String,
    val createdAtMs: Long,
    val files: List<CodingRevisionFile>
)

@Serializable
data class CodingWorkspaceState(
    val schemaVersion: Int = 1,
    val projects: List<CodingProject> = emptyList(),
    val activeProjectId: String? = null,
    val revisions: List<CodingRevision> = emptyList()
)

@Serializable
data class CodingFileInfo(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val modifiedAtMs: Long
)

@Serializable
data class CodingReadResult(
    val projectId: String,
    val path: String,
    val sha256: String,
    val totalChars: Int,
    val offset: Int,
    val nextOffset: Int,
    val hasMore: Boolean,
    val text: String
)

@Serializable
data class CodingWriteResult(
    val projectId: String,
    val path: String,
    val sha256: String,
    val previousSha256: String?,
    val changed: Boolean,
    val sizeBytes: Long
)

@Serializable
enum class CodingDiffStatus {
    ADDED,
    MODIFIED,
    DELETED
}

@Serializable
data class CodingDiffChange(
    val path: String,
    val status: CodingDiffStatus,
    val patch: String
)

@Serializable
data class CodingDiffResult(
    val baseRevisionId: String?,
    val changes: List<CodingDiffChange>,
    val patch: String,
    val truncated: Boolean
)

@Serializable
data class CodingSearchHit(
    val path: String,
    val line: Int,
    val column: Int,
    val preview: String
)

open class CodingWorkspaceException(
    message: String,
    val code: String
) : IllegalArgumentException(message)

class CodingVersionConflictException(
    val currentSha256: String?
) : CodingWorkspaceException(
    "Expected file version does not match the current workspace content",
    "CODING_VERSION_CONFLICT"
)

/**
 * App-private persistent code workspace. All file access is constrained to a validated project
 * tree under [rootDir]; snapshot content is content-addressed and current files remain editable.
 */
class PersistentCodingWorkspace(
    private val rootDir: File
) {
    private val stateFile = File(rootDir, "workspace.json")
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private var loadedState: CodingWorkspaceState? = null

    suspend fun state(): CodingWorkspaceState = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            current()
        }
    }

    suspend fun createProject(name: String): CodingProject = mutex.withLock {
        withContext(Dispatchers.IO) { createProjectLocked(name) }
    }

    suspend fun selectProject(projectId: String): CodingProject = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = requireProject(projectId)
            save(current().copy(activeProjectId = project.id))
            project
        }
    }

    suspend fun listFiles(projectId: String? = null): List<CodingFileInfo> = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            listFilesLocked(project)
        }
    }

    suspend fun readFile(
        projectId: String? = null,
        path: String,
        offset: Int = 0,
        maxChars: Int = 12_000
    ): CodingReadResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val normalized = normalizePath(path)
            val target = resolveTreeFile(project.id, normalized)
            if (!target.isFile) throw CodingWorkspaceException("File not found: $normalized", "CODING_FILE_NOT_FOUND")
            val bytes = target.readBytes()
            val content = bytes.toString(Charsets.UTF_8)
            if (offset !in 0..content.length) {
                throw CodingWorkspaceException("Read offset is outside the file", "CODING_INVALID_OFFSET")
            }
            val limit = maxChars.coerceIn(1, MAX_READ_CHARS)
            var end = minOf(content.length, offset + limit)
            if (end in 1 until content.length &&
                content[end - 1].isHighSurrogate() && content[end].isLowSurrogate()
            ) {
                end--
            }
            CodingReadResult(
                projectId = project.id,
                path = normalized,
                sha256 = sha256(bytes),
                totalChars = content.length,
                offset = offset,
                nextOffset = end,
                hasMore = end < content.length,
                text = content.substring(offset, end)
            )
        }
    }

    suspend fun writeFile(
        projectId: String? = null,
        path: String,
        text: String,
        expectedSha256: String? = null
    ): CodingWriteResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            writeFileLocked(resolveProject(projectId), normalizePath(path), text, expectedSha256)
        }
    }

    suspend fun editFile(
        projectId: String? = null,
        path: String,
        oldText: String,
        newText: String,
        expectedSha256: String? = null
    ): CodingWriteResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val normalized = normalizePath(path)
            val target = resolveTreeFile(project.id, normalized)
            if (!target.isFile) throw CodingWorkspaceException("File not found: $normalized", "CODING_FILE_NOT_FOUND")
            val original = target.readBytes().toString(Charsets.UTF_8)
            val first = original.indexOf(oldText)
            require(oldText.isNotEmpty()) { "old_text cannot be empty" }
            if (first < 0) {
                throw CodingWorkspaceException("old_text was not found", "CODING_EDIT_NOT_FOUND")
            }
            if (original.indexOf(oldText, first + oldText.length) >= 0) {
                throw CodingWorkspaceException("old_text must match exactly once", "CODING_EDIT_NOT_UNIQUE")
            }
            val replaced = original.replaceRange(first, first + oldText.length, newText)
            writeFileLocked(project, normalized, replaced, expectedSha256)
        }
    }

    suspend fun deleteFile(
        projectId: String? = null,
        path: String,
        expectedSha256: String? = null
    ): CodingWriteResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val normalized = normalizePath(path)
            val target = resolveTreeFile(project.id, normalized)
            if (!target.isFile) throw CodingWorkspaceException("File not found: $normalized", "CODING_FILE_NOT_FOUND")
            val previous = target.readBytes()
            val currentHash = sha256(previous)
            checkExpected(expectedSha256, currentHash)
            Files.delete(target.toPath())
            pruneEmptyParents(target.parentFile, treeDir(project.id))
            touchProject(project.id)
            CodingWriteResult(
                projectId = project.id,
                path = normalized,
                sha256 = sha256(ByteArray(0)),
                previousSha256 = currentHash,
                changed = true,
                sizeBytes = 0
            )
        }
    }

    suspend fun moveFile(
        projectId: String? = null,
        fromPath: String,
        toPath: String,
        expectedSha256: String? = null,
        overwrite: Boolean = false
    ): CodingWriteResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val sourceName = normalizePath(fromPath)
            val destinationName = normalizePath(toPath)
            val source = resolveTreeFile(project.id, sourceName)
            if (!source.isFile) throw CodingWorkspaceException("File not found: $sourceName", "CODING_FILE_NOT_FOUND")
            val bytes = source.readBytes()
            val currentHash = sha256(bytes)
            checkExpected(expectedSha256, currentHash)
            val destination = resolveTreeFile(project.id, destinationName)
            if (destination.exists() && destination.isDirectory) {
                throw CodingWorkspaceException("Destination is a directory", "CODING_PATH_CONFLICT")
            }
            if (destination.exists() && !overwrite) {
                throw CodingWorkspaceException("Destination already exists: $destinationName", "CODING_TARGET_EXISTS")
            }
            ensureParentDirectories(destination.parentFile, treeDir(project.id))
            atomicWrite(destination, bytes)
            if (source.canonicalPath != destination.canonicalPath) {
                Files.delete(source.toPath())
                pruneEmptyParents(source.parentFile, treeDir(project.id))
            }
            touchProject(project.id)
            CodingWriteResult(
                projectId = project.id,
                path = destinationName,
                sha256 = currentHash,
                previousSha256 = currentHash.takeIf { sourceName == destinationName },
                changed = sourceName != destinationName,
                sizeBytes = bytes.size.toLong()
            )
        }
    }

    suspend fun search(
        projectId: String? = null,
        query: String,
        caseSensitive: Boolean = false,
        maxResults: Int = 50
    ): List<CodingSearchHit> = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            if (query.isBlank() || query.length > 200) {
                throw CodingWorkspaceException("Search query must contain 1..200 characters", "CODING_INVALID_QUERY")
            }
            val project = resolveProject(projectId)
            val limit = maxResults.coerceIn(1, 100)
            val hits = mutableListOf<CodingSearchHit>()
            val target = query.let { if (caseSensitive) it else it.lowercase() }
            for (file in listFilesLocked(project)) {
                val bytes = resolveTreeFile(project.id, file.path).readBytes()
                if (bytes.any { it.toInt() == 0 }) continue
                val lines = bytes.toString(Charsets.UTF_8).split('\n')
                for ((lineIndex, line) in lines.withIndex()) {
                    val haystack = if (caseSensitive) line else line.lowercase()
                    var searchFrom = 0
                    while (hits.size < limit) {
                        val column = haystack.indexOf(target, searchFrom)
                        if (column < 0) break
                        hits += CodingSearchHit(
                            path = file.path,
                            line = lineIndex + 1,
                            column = column + 1,
                            preview = line.trim().take(240)
                        )
                        searchFrom = column + target.length.coerceAtLeast(1)
                    }
                    if (hits.size >= limit) break
                }
                if (hits.size >= limit) break
            }
            hits
        }
    }

    suspend fun snapshot(projectId: String? = null, message: String): CodingRevision = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val cleanMessage = message.trim()
            if (cleanMessage.isEmpty() || cleanMessage.length > 160) {
                throw CodingWorkspaceException("Snapshot message must contain 1..160 characters", "CODING_INVALID_MESSAGE")
            }
            val files = listFilesLocked(project)
            val manifest = files.map { info ->
                val bytes = resolveTreeFile(project.id, info.path).readBytes()
                val hash = sha256(bytes)
                if (hash != info.sha256) {
                    throw CodingWorkspaceException("File changed while snapshotting", "CODING_CONCURRENT_CHANGE")
                }
                val objectFile = blobFile(project.id, hash)
                if (!objectFile.isFile) atomicWrite(objectFile, bytes)
                CodingRevisionFile(info.path, hash, bytes.size.toLong())
            }
            val existing = current().revisions.filter { it.projectId == project.id }
            val revision = CodingRevision(
                id = "rev-${UUID.randomUUID().toString().replace("-", "").take(12)}",
                projectId = project.id,
                sequence = (existing.maxOfOrNull { it.sequence } ?: 0) + 1,
                message = cleanMessage,
                createdAtMs = System.currentTimeMillis(),
                files = manifest
            )
            val retainedForProject = (existing + revision).takeLast(MAX_REVISIONS_PER_PROJECT)
            val retainedIds = retainedForProject.map { it.id }.toSet()
            val next = current().copy(
                projects = current().projects.map {
                    if (it.id == project.id) it.copy(updatedAtMs = revision.createdAtMs) else it
                },
                revisions = current().revisions.filterNot { it.projectId == project.id } + retainedForProject
            ).let { state ->
                state.copy(revisions = state.revisions.filter { it.projectId != project.id || it.id in retainedIds })
            }
            save(next)
            revision
        }
    }

    suspend fun history(projectId: String? = null): List<CodingRevision> = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            current().revisions.filter { it.projectId == project.id }.sortedByDescending { it.sequence }
        }
    }

    suspend fun diff(projectId: String? = null, revisionId: String? = null): CodingDiffResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val revisions = current().revisions.filter { it.projectId == project.id }
            val base = if (revisionId == null) {
                revisions.maxByOrNull { it.sequence }
            } else {
                revisions.firstOrNull { it.id == revisionId }
                    ?: throw CodingWorkspaceException("Revision not found: $revisionId", "CODING_REVISION_NOT_FOUND")
            }
            val oldFiles = base?.files.orEmpty().associateBy { it.path }
            val newFiles = listFilesLocked(project).associateBy { it.path }
            val changes = mutableListOf<CodingDiffChange>()
            val paths = (oldFiles.keys + newFiles.keys).sorted()
            for (path in paths) {
                val old = oldFiles[path]
                val new = newFiles[path]
                val status = when {
                    old == null -> CodingDiffStatus.ADDED
                    new == null -> CodingDiffStatus.DELETED
                    else -> CodingDiffStatus.MODIFIED
                }
                if (status == CodingDiffStatus.MODIFIED && old?.blobHash == new?.sha256) continue
                val oldBytes = old?.let { readObject(project.id, it.blobHash, it.sizeBytes) }
                val newBytes = new?.let { resolveTreeFile(project.id, path).readBytes() }
                val patch = if (oldBytes?.any { it.toInt() == 0 } == true ||
                    newBytes?.any { it.toInt() == 0 } == true
                ) {
                    "Binary file changed: $path"
                } else {
                    UnifiedLineDiff.render(
                        path = path,
                        oldText = oldBytes?.toString(Charsets.UTF_8),
                        newText = newBytes?.toString(Charsets.UTF_8)
                    )
                }
                changes += CodingDiffChange(path, status, patch)
            }
            val fullPatch = changes.joinToString("\n") { it.patch }.trim()
            val truncated = fullPatch.length > MAX_PATCH_CHARS
            CodingDiffResult(
                baseRevisionId = base?.id,
                changes = changes,
                patch = if (truncated) {
                    fullPatch.take(MAX_PATCH_CHARS - 1) + "…"
                } else fullPatch,
                truncated = truncated
            )
        }
    }

    suspend fun restoreRevision(projectId: String? = null, revisionId: String): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val project = resolveProject(projectId)
            val revision = current().revisions.firstOrNull {
                it.projectId == project.id && it.id == revisionId
            } ?: throw CodingWorkspaceException("Revision not found: $revisionId", "CODING_REVISION_NOT_FOUND")
            val tree = treeDir(project.id)
            if (!tree.toPath().startsWith(rootDir.canonicalFile.toPath())) {
                throw CodingWorkspaceException("Project tree escaped workspace", "CODING_PATH_INVALID")
            }
            tree.listFiles()?.forEach { it.deleteRecursively() }
            ensureParentDirectories(tree, rootDir)
            revision.files.forEach { file ->
                val bytes = readObject(project.id, file.blobHash, file.sizeBytes)
                val target = resolveTreeFile(project.id, file.path)
                atomicWrite(target, bytes)
            }
            touchProject(project.id)
            revision.files.size
        }
    }

    private fun createProjectLocked(name: String): CodingProject {
        ensureLoaded()
        val cleanName = name.trim()
        if (cleanName.isEmpty() || cleanName.length > 64 ||
            cleanName.any { it.isISOControl() }
        ) {
            throw CodingWorkspaceException("Project name must contain 1..64 printable characters", "CODING_INVALID_PROJECT")
        }
        val existing = current().projects
        if (existing.size >= MAX_PROJECTS) {
            throw CodingWorkspaceException("Project limit reached", "CODING_PROJECT_LIMIT")
        }
        val now = System.currentTimeMillis()
        val id = "code-" + UUID.randomUUID().toString().replace("-", "").take(10)
        val project = CodingProject(id, cleanName, now, now)
        treeDir(id).mkdirs()
        objectsDir(id).mkdirs()
        save(current().copy(projects = existing + project, activeProjectId = id))
        return project
    }

    private fun writeFileLocked(
        project: CodingProject,
        path: String,
        text: String,
        expectedSha256: String?
    ): CodingWriteResult {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FILE_BYTES) {
            throw CodingWorkspaceException("File exceeds the size limit", "CODING_FILE_LIMIT")
        }
        val target = resolveTreeFile(project.id, path)
        if (target.exists() && target.isDirectory) {
            throw CodingWorkspaceException("Path is a directory", "CODING_PATH_CONFLICT")
        }
        val previous = if (target.isFile) target.readBytes() else null
        val previousHash = previous?.let(::sha256)
        checkExpected(expectedSha256, previousHash)
        val currentFiles = listFilesLocked(project)
        if (previous == null && currentFiles.size >= MAX_FILES_PER_PROJECT) {
            throw CodingWorkspaceException("Project file count limit reached", "CODING_FILE_COUNT_LIMIT")
        }
        val projectedBytes = currentFiles
            .filterNot { it.path == path }
            .sumOf { it.sizeBytes } + bytes.size.toLong()
        if (projectedBytes > MAX_PROJECT_BYTES) {
            throw CodingWorkspaceException("Project size limit reached", "CODING_PROJECT_SIZE_LIMIT")
        }
        if (previous != null && previous.contentEquals(bytes)) {
            return CodingWriteResult(project.id, path, sha256(bytes), previousHash, changed = false, bytes.size.toLong())
        }
        ensureParentDirectories(target.parentFile, treeDir(project.id))
        atomicWrite(target, bytes)
        touchProject(project.id)
        return CodingWriteResult(
            projectId = project.id,
            path = path,
            sha256 = sha256(bytes),
            previousSha256 = previousHash,
            changed = true,
            sizeBytes = bytes.size.toLong()
        )
    }

    private fun listFilesLocked(project: CodingProject): List<CodingFileInfo> {
        val tree = treeDir(project.id)
        if (!tree.isDirectory) return emptyList()
        return tree.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val bytes = file.readBytes()
                CodingFileInfo(
                    path = file.relativeTo(tree).path.replace(File.separatorChar, '/'),
                    sizeBytes = bytes.size.toLong(),
                    sha256 = sha256(bytes),
                    modifiedAtMs = file.lastModified()
                )
            }
            .sortedBy { it.path }
            .toList()
    }

    private fun touchProject(projectId: String) {
        val now = System.currentTimeMillis()
        save(current().copy(
            projects = current().projects.map {
                if (it.id == projectId) it.copy(updatedAtMs = now) else it
            }
        ))
    }

    private fun resolveProject(projectId: String?): CodingProject {
        val resolved = projectId?.trim()?.takeIf(String::isNotBlank) ?: current().activeProjectId
            ?: throw CodingWorkspaceException("No coding project is active", "CODING_PROJECT_REQUIRED")
        return requireProject(resolved)
    }

    private fun requireProject(projectId: String): CodingProject =
        current().projects.firstOrNull { it.id == projectId }
            ?: throw CodingWorkspaceException("Project not found: $projectId", "CODING_PROJECT_NOT_FOUND")

    private fun normalizePath(raw: String): String {
        val value = raw.trim()
        val segments = value.split('/')
        if (value.length !in 1..512 || '\\' in value || '\u0000' in value ||
            value.startsWith('/') || segments.size > 16 ||
            segments.any {
                it.isBlank() || it == "." || it == ".." || it.length > 120 ||
                    it.any(Char::isISOControl)
            }
        ) {
            throw CodingWorkspaceException("Invalid workspace path", "CODING_PATH_INVALID")
        }
        return segments.joinToString("/")
    }

    private fun treeDir(projectId: String): File = File(rootDir, "projects/$projectId/tree").canonicalFile

    private fun objectsDir(projectId: String): File = File(rootDir, "projects/$projectId/objects").canonicalFile

    private fun blobFile(projectId: String, hash: String): File =
        File(objectsDir(projectId), "${hash.take(2)}/$hash").canonicalFile

    private fun resolveTreeFile(projectId: String, normalizedPath: String): File {
        val tree = treeDir(projectId)
        val target = File(tree, normalizedPath).canonicalFile
        if (!target.toPath().startsWith(tree.toPath())) {
            throw CodingWorkspaceException("Workspace path escaped project root", "CODING_PATH_INVALID")
        }
        return target
    }

    private fun ensureParentDirectories(parent: File, tree: File) {
        if (!parent.toPath().startsWith(tree.toPath())) {
            throw CodingWorkspaceException("Workspace path escaped project root", "CODING_PATH_INVALID")
        }
        var cursor = parent
        while (cursor.toPath() != tree.toPath() && !cursor.exists()) {
            cursor = cursor.parentFile ?: break
        }
        if (cursor.exists() && !cursor.isDirectory) {
            throw CodingWorkspaceException("A file blocks the target directory path", "CODING_PATH_CONFLICT")
        }
        if (!parent.exists() && !parent.mkdirs()) {
            throw CodingWorkspaceException("Unable to create workspace directory", "CODING_IO_ERROR")
        }
    }

    private fun pruneEmptyParents(start: File?, stopAt: File) {
        var current = start
        while (current != null && current.canonicalPath != stopAt.canonicalPath) {
            val children = current.listFiles()
            if (children == null || children.isEmpty()) {
                current.delete()
                current = current.parentFile
            } else {
                break
            }
        }
    }

    private fun checkExpected(expected: String?, actual: String?) {
        if (expected != null && expected != actual) {
            throw CodingVersionConflictException(actual)
        }
    }

    private fun readObject(projectId: String, hash: String, sizeBytes: Long): ByteArray {
        val file = blobFile(projectId, hash)
        if (!file.isFile) {
            throw CodingWorkspaceException("Snapshot object is missing", "CODING_OBJECT_MISSING")
        }
        val bytes = file.readBytes()
        if (bytes.size.toLong() != sizeBytes || sha256(bytes) != hash) {
            throw CodingWorkspaceException("Snapshot object is corrupted", "CODING_OBJECT_CORRUPTED")
        }
        return bytes
    }

    private fun ensureLoaded() {
        if (loadedState != null) return
        if (!stateFile.isFile) {
            loadedState = CodingWorkspaceState()
            return
        }
        loadedState = runCatching {
            json.decodeFromString<CodingWorkspaceState>(stateFile.readText())
        }.getOrElse { error ->
            throw CodingWorkspaceException(
                "Coding workspace metadata is invalid: ${error.message.orEmpty().take(120)}",
                "CODING_STATE_CORRUPTED"
            )
        }
    }

    private fun current(): CodingWorkspaceState = checkNotNull(loadedState)

    private fun save(next: CodingWorkspaceState) {
        atomicWrite(stateFile, json.encodeToString(next).toByteArray(Charsets.UTF_8))
        loadedState = next
    }

    private fun atomicWrite(file: File, bytes: ByteArray) {
        ensureParentDirectories(file.parentFile ?: rootDir, rootDir.canonicalFile)
        val temporary = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            Files.write(temporary.toPath(), bytes)
            try {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        const val MAX_PROJECTS = 12
        const val MAX_FILES_PER_PROJECT = 300
        const val MAX_FILE_BYTES = 512 * 1024
        const val MAX_PROJECT_BYTES = 8L * 1024 * 1024
        const val MAX_REVISIONS_PER_PROJECT = 200
        const val MAX_READ_CHARS = 20_000
        const val MAX_PATCH_CHARS = 80_000
    }
}

internal object UnifiedLineDiff {
    private enum class Kind { EQUAL, DELETE, INSERT }

    private data class Op(val kind: Kind, val line: String)

    fun render(path: String, oldText: String?, newText: String?): String {
        if (oldText == newText) return ""
        val oldLines = lines(oldText)
        val newLines = lines(newText)
        val ops = operations(oldLines, newLines)
        val changed = ops.indices.filter { ops[it].kind != Kind.EQUAL }
        if (changed.isEmpty()) return ""
        val hunks = mutableListOf<IntRange>()
        for (index in changed) {
            val start = (index - CONTEXT).coerceAtLeast(0)
            val end = (index + CONTEXT).coerceAtMost(ops.lastIndex)
            val last = hunks.lastOrNull()
            if (last != null && start <= last.last + 1) {
                hunks[hunks.lastIndex] = last.first..maxOf(last.last, end)
            } else {
                hunks += start..end
            }
        }
        val oldBefore = IntArray(ops.size + 1)
        val newBefore = IntArray(ops.size + 1)
        for (index in ops.indices) {
            oldBefore[index + 1] = oldBefore[index] + if (ops[index].kind != Kind.INSERT) 1 else 0
            newBefore[index + 1] = newBefore[index] + if (ops[index].kind != Kind.DELETE) 1 else 0
        }
        return buildString {
            append("--- a/").append(path).append('\n')
            append("+++ b/").append(path)
            for (hunk in hunks) {
                val slice = ops.subList(hunk.first, hunk.last + 1)
                val oldCount = slice.count { it.kind != Kind.INSERT }
                val newCount = slice.count { it.kind != Kind.DELETE }
                val oldStart = oldBefore[hunk.first] + if (oldCount == 0) 0 else 1
                val newStart = newBefore[hunk.first] + if (newCount == 0) 0 else 1
                append("\n@@ -").append(oldStart).append(',').append(oldCount)
                append(" +").append(newStart).append(',').append(newCount).append(" @@")
                slice.forEach { op ->
                    append('\n')
                    append(
                        when (op.kind) {
                            Kind.EQUAL -> ' '
                            Kind.DELETE -> '-'
                            Kind.INSERT -> '+'
                        }
                    )
                    append(op.line)
                }
            }
        }
    }

    private fun operations(oldLines: List<String>, newLines: List<String>): List<Op> {
        if (oldLines.size.toLong() * newLines.size <= MAX_DP_CELLS) {
            val width = newLines.size + 1
            val dp = IntArray((oldLines.size + 1) * width)
            for (i in oldLines.lastIndex downTo 0) {
                for (j in newLines.lastIndex downTo 0) {
                    dp[i * width + j] = if (oldLines[i] == newLines[j]) {
                        dp[(i + 1) * width + j + 1] + 1
                    } else {
                        maxOf(dp[(i + 1) * width + j], dp[i * width + j + 1])
                    }
                }
            }
            val result = mutableListOf<Op>()
            var i = 0
            var j = 0
            while (i < oldLines.size && j < newLines.size) {
                when {
                    oldLines[i] == newLines[j] -> {
                        result += Op(Kind.EQUAL, oldLines[i]); i++; j++
                    }
                    dp[(i + 1) * width + j] >= dp[i * width + j + 1] -> {
                        result += Op(Kind.DELETE, oldLines[i]); i++
                    }
                    else -> {
                        result += Op(Kind.INSERT, newLines[j]); j++
                    }
                }
            }
            while (i < oldLines.size) result += Op(Kind.DELETE, oldLines[i++])
            while (j < newLines.size) result += Op(Kind.INSERT, newLines[j++])
            return mergeAdjacent(result)
        }
        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size &&
            oldLines[prefix] == newLines[prefix]
        ) {
            prefix++
        }
        var suffix = 0
        while (suffix < oldLines.size - prefix && suffix < newLines.size - prefix &&
            oldLines[oldLines.lastIndex - suffix] == newLines[newLines.lastIndex - suffix]
        ) {
            suffix++
        }
        return buildList {
            oldLines.take(prefix).forEach { add(Op(Kind.EQUAL, it)) }
            oldLines.subList(prefix, oldLines.size - suffix).forEach { add(Op(Kind.DELETE, it)) }
            newLines.subList(prefix, newLines.size - suffix).forEach { add(Op(Kind.INSERT, it)) }
            oldLines.takeLast(suffix).forEach { add(Op(Kind.EQUAL, it)) }
        }
    }

    private fun mergeAdjacent(ops: List<Op>): List<Op> {
        val result = mutableListOf<Op>()
        ops.forEach { op ->
            val last = result.lastOrNull()
            if (last?.kind == Kind.DELETE && op.kind == Kind.INSERT ||
                last?.kind == Kind.INSERT && op.kind == Kind.DELETE
            ) {
                // Preserve deterministic delete-before-insert grouping within a changed hunk.
                result += op
            } else {
                result += op
            }
        }
        return result
    }

    private fun lines(value: String?): List<String> =
        if (value == null || value.isEmpty()) emptyList() else value.removeSuffix("\r").split('\n')

    private const val CONTEXT = 3
    private const val MAX_DP_CELLS = 700 * 700
}
