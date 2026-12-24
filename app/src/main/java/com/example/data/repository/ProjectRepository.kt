package com.example.data.repository

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.ProjectEntity
import com.example.data.local.ProjectFileEntity
import com.example.data.local.SnapshotEntity
import com.example.data.local.TaskItemEntity
import com.example.data.model.BuildStatus
import com.example.data.model.SnapshotFileItem
import com.example.data.model.TechStack
import com.example.data.model.UndoRedoState
import com.example.data.security.PathValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ProjectRepository(
    private val context: Context,
    private val db: AppDatabase
) {
    private val projectDao = db.projectDao()
    private val fileDao = db.projectFileDao()
    private val snapshotDao = db.snapshotDao()
    private val taskDao = db.taskDao()

    private val fsMutex = Mutex()

    private data class UndoEntry(
        val label: String,
        val files: Map<String, String>
    )

    private val undoStacks = mutableMapOf<String, ArrayDeque<UndoEntry>>()
    private val redoStacks = mutableMapOf<String, ArrayDeque<UndoEntry>>()
    private val _undoRedoStates = MutableStateFlow<Map<String, UndoRedoState>>(emptyMap())
    val undoRedoStates: StateFlow<Map<String, UndoRedoState>> = _undoRedoStates.asStateFlow()

    fun observeProjects(): Flow<List<ProjectEntity>> = projectDao.observeAllProjects()
    fun observeProject(projectId: String): Flow<ProjectEntity?> = projectDao.observeProject(projectId)
    fun observeFiles(projectId: String): Flow<List<ProjectFileEntity>> = fileDao.observeFiles(projectId)
    fun observeSnapshots(projectId: String): Flow<List<SnapshotEntity>> = snapshotDao.observeSnapshots(projectId)
    fun observeTasks(projectId: String): Flow<List<TaskItemEntity>> = taskDao.observeTasks(projectId)

    suspend fun getProject(projectId: String): ProjectEntity? = projectDao.getProject(projectId)
    suspend fun getFiles(projectId: String): List<ProjectFileEntity> = fileDao.getFiles(projectId)

    fun getWorkspaceDir(projectId: String): File {
        val dir = File(context.filesDir, "workspaces/$projectId")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    suspend fun createProject(
        name: String,
        description: String,
        prompt: String,
        techStack: TechStack,
        initialFiles: Map<String, String> = defaultStarterFiles(name, techStack)
    ): ProjectEntity = fsMutex.withLock {
        val now = System.currentTimeMillis()
        val projectId = UUID.randomUUID().toString()
        val project = ProjectEntity(
            id = projectId,
            name = name.trim().ifEmpty { "Untitled Project" },
            description = description.trim(),
            prompt = prompt.trim(),
            techStack = techStack.name,
            buildStatus = BuildStatus.IDLE.name,
            lastBuildSummary = "Workspace initialized",
            createdAt = now,
            updatedAt = now
        )
        projectDao.insertProject(project)

        val entities = initialFiles.entries.mapNotNull { (rawPath, content) ->
            val validPath = PathValidator.normalizeAndValidate(rawPath).getOrNull() ?: return@mapNotNull null
            ProjectFileEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                path = validPath,
                content = content,
                language = PathValidator.inferLanguage(validPath),
                updatedAt = now
            )
        }
        fileDao.upsertFiles(entities)
        syncWorkspaceDiskLocked(projectId, entities)

        val initialSnapshot = createSnapshotInternal(
            projectId = projectId,
            name = "v0.1 Initial Workspace",
            message = "Initial project creation",
            isAuto = true,
            isVerifiedWorking = false,
            files = entities
        )
        val updated = project.copy(activeSnapshotId = initialSnapshot.id)
        projectDao.updateProject(updated)
        updated
    }

    suspend fun renameProject(projectId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val existing = projectDao.getProject(projectId) ?: return
        projectDao.updateProject(existing.copy(name = clean, updatedAt = System.currentTimeMillis()))
    }

    suspend fun updateProjectSettings(
        projectId: String,
        name: String,
        description: String,
        techStack: TechStack
    ) {
        val existing = projectDao.getProject(projectId) ?: return
        projectDao.updateProject(
            existing.copy(
                name = name.trim().ifEmpty { existing.name },
                description = description.trim(),
                techStack = techStack.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun updateBuildStatus(projectId: String, status: BuildStatus, summary: String) {
        val existing = projectDao.getProject(projectId) ?: return
        projectDao.updateProject(
            existing.copy(
                buildStatus = status.name,
                lastBuildSummary = summary,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun duplicateProject(projectId: String): ProjectEntity? = fsMutex.withLock {
        val original = projectDao.getProject(projectId) ?: return@withLock null
        val files = fileDao.getFiles(projectId)
        val now = System.currentTimeMillis()
        val copyId = UUID.randomUUID().toString()
        val copy = original.copy(
            id = copyId,
            name = "${original.name} (Copy)",
            createdAt = now,
            updatedAt = now,
            activeSnapshotId = null
        )
        projectDao.insertProject(copy)
        val copiedFiles = files.map {
            it.copy(id = UUID.randomUUID().toString(), projectId = copyId, updatedAt = now)
        }
        fileDao.upsertFiles(copiedFiles)
        syncWorkspaceDiskLocked(copyId, copiedFiles)
        createSnapshotInternal(
            projectId = copyId,
            name = "v1.0 Duplicated",
            message = "Duplicated from ${original.name}",
            isAuto = true,
            isVerifiedWorking = original.buildStatus == BuildStatus.SUCCESS.name,
            files = copiedFiles
        )
        copy
    }

    suspend fun deleteProject(projectId: String) = fsMutex.withLock {
        projectDao.deleteProject(projectId)
        withContext(Dispatchers.IO) {
            File(context.filesDir, "workspaces/$projectId").deleteRecursively()
        }
        undoStacks.remove(projectId)
        redoStacks.remove(projectId)
        publishUndoRedoState(projectId)
    }

    suspend fun writeFile(
        projectId: String,
        rawPath: String,
        content: String,
        recordUndo: Boolean = true,
        undoLabel: String = "Edit $rawPath"
    ): Result<ProjectFileEntity> = fsMutex.withLock {
        val normalizedResult = PathValidator.normalizeAndValidate(rawPath)
        val validPath = normalizedResult.getOrElse { return@withLock Result.failure(it) }

        val currentFiles = fileDao.getFiles(projectId)
        if (recordUndo) {
            pushUndoLocked(projectId, undoLabel, currentFiles.associate { it.path to it.content })
        }

        val now = System.currentTimeMillis()
        val existing = currentFiles.firstOrNull { it.path == validPath }
        val entity = ProjectFileEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            projectId = projectId,
            path = validPath,
            content = content,
            language = PathValidator.inferLanguage(validPath),
            updatedAt = now
        )
        fileDao.upsertFile(entity)
        writeFileDiskLocked(projectId, validPath, content)
        touchProjectLocked(projectId, now)
        Result.success(entity)
    }

    suspend fun applyBatchFiles(
        projectId: String,
        filesToWrite: Map<String, String>,
        filesToDelete: List<String> = emptyList(),
        undoLabel: String = "Batch update",
        autoSnapshotBefore: Boolean = true,
        snapshotLabel: String = "Auto-backup before changes"
    ): Result<Unit> = fsMutex.withLock {
        val currentFiles = fileDao.getFiles(projectId)
        if (autoSnapshotBefore && currentFiles.isNotEmpty()) {
            val project = projectDao.getProject(projectId)
            createSnapshotInternal(
                projectId = projectId,
                name = snapshotLabel,
                message = "Automatic safety snapshot before batch modification",
                isAuto = true,
                isVerifiedWorking = project?.buildStatus == BuildStatus.SUCCESS.name,
                files = currentFiles
            )
        }
        pushUndoLocked(projectId, undoLabel, currentFiles.associate { it.path to it.content })

        val now = System.currentTimeMillis()
        for (rawDel in filesToDelete) {
            val validDel = PathValidator.normalizeAndValidate(rawDel).getOrElse {
                return@withLock Result.failure(it)
            }
            fileDao.deleteFile(projectId, validDel)
            withContext(Dispatchers.IO) {
                File(getWorkspaceDir(projectId), validDel).delete()
            }
        }

        val updatedEntities = mutableListOf<ProjectFileEntity>()
        for ((rawPath, content) in filesToWrite) {
            val validPath = PathValidator.normalizeAndValidate(rawPath).getOrElse {
                return@withLock Result.failure(it)
            }
            val existing = currentFiles.firstOrNull { it.path == validPath }
            updatedEntities += ProjectFileEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                projectId = projectId,
                path = validPath,
                content = content,
                language = PathValidator.inferLanguage(validPath),
                updatedAt = now
            )
        }
        if (updatedEntities.isNotEmpty()) {
            fileDao.upsertFiles(updatedEntities)
            updatedEntities.forEach { writeFileDiskLocked(projectId, it.path, it.content) }
        }
        touchProjectLocked(projectId, now)
        Result.success(Unit)
    }

    suspend fun renameFile(projectId: String, oldPath: String, newRawPath: String): Result<Unit> = fsMutex.withLock {
        val validNew = PathValidator.normalizeAndValidate(newRawPath).getOrElse { return@withLock Result.failure(it) }
        val currentFiles = fileDao.getFiles(projectId)
        val target = currentFiles.firstOrNull { it.path == oldPath }
            ?: return@withLock Result.failure(IllegalArgumentException("Source file not found: $oldPath"))
        if (currentFiles.any { it.path == validNew }) {
            return@withLock Result.failure(IllegalArgumentException("Destination already exists: $validNew"))
        }

        pushUndoLocked(projectId, "Rename $oldPath -> $validNew", currentFiles.associate { it.path to it.content })
        val now = System.currentTimeMillis()
        fileDao.deleteFile(projectId, oldPath)
        val renamed = target.copy(
            id = UUID.randomUUID().toString(),
            path = validNew,
            language = PathValidator.inferLanguage(validNew),
            updatedAt = now
        )
        fileDao.upsertFile(renamed)
        withContext(Dispatchers.IO) {
            File(getWorkspaceDir(projectId), oldPath).delete()
        }
        writeFileDiskLocked(projectId, validNew, renamed.content)
        touchProjectLocked(projectId, now)
        Result.success(Unit)
    }

    suspend fun deleteFile(projectId: String, path: String): Result<Unit> = fsMutex.withLock {
        val validPath = PathValidator.normalizeAndValidate(path).getOrElse { return@withLock Result.failure(it) }
        val currentFiles = fileDao.getFiles(projectId)
        pushUndoLocked(projectId, "Delete $validPath", currentFiles.associate { it.path to it.content })
        fileDao.deleteFile(projectId, validPath)
        withContext(Dispatchers.IO) {
            File(getWorkspaceDir(projectId), validPath).delete()
        }
        touchProjectLocked(projectId, System.currentTimeMillis())
        Result.success(Unit)
    }

    suspend fun createSnapshot(
        projectId: String,
        name: String,
        message: String,
        isAuto: Boolean = false,
        isVerifiedWorking: Boolean = false
    ): SnapshotEntity = fsMutex.withLock {
        val files = fileDao.getFiles(projectId)
        val snap = createSnapshotInternal(projectId, name, message, isAuto, isVerifiedWorking, files)
        val proj = projectDao.getProject(projectId)
        if (proj != null) {
            projectDao.updateProject(proj.copy(activeSnapshotId = snap.id, updatedAt = System.currentTimeMillis()))
        }
        snap
    }

    suspend fun restoreSnapshot(projectId: String, snapshotId: String): Result<Unit> = fsMutex.withLock {
        val targetSnap = snapshotDao.getSnapshot(snapshotId)
            ?: return@withLock Result.failure(IllegalArgumentException("Snapshot not found"))
        val currentFiles = fileDao.getFiles(projectId)
        val project = projectDao.getProject(projectId)

        // Protect latest working state before rollback
        if (currentFiles.isNotEmpty()) {
            createSnapshotInternal(
                projectId = projectId,
                name = "Pre-rollback backup",
                message = "Saved before restoring '${targetSnap.name}'",
                isAuto = true,
                isVerifiedWorking = project?.buildStatus == BuildStatus.SUCCESS.name,
                files = currentFiles
            )
        }
        pushUndoLocked(projectId, "Restore ${targetSnap.name}", currentFiles.associate { it.path to it.content })

        val parsedFiles = parseSnapshotFiles(targetSnap.filesJson)
        replaceAllFilesLocked(projectId, parsedFiles.associate { it.path to it.content })
        if (project != null) {
            projectDao.updateProject(
                project.copy(
                    activeSnapshotId = targetSnap.id,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        Result.success(Unit)
    }

    suspend fun undo(projectId: String): Boolean = fsMutex.withLock {
        val stack = undoStacks[projectId] ?: return@withLock false
        if (stack.isEmpty()) return@withLock false
        val previous = stack.removeLast()
        val currentMap = fileDao.getFiles(projectId).associate { it.path to it.content }
        redoStacks.getOrPut(projectId) { ArrayDeque() }.addLast(UndoEntry(previous.label, currentMap))
        replaceAllFilesLocked(projectId, previous.files)
        publishUndoRedoState(projectId)
        true
    }

    suspend fun redo(projectId: String): Boolean = fsMutex.withLock {
        val stack = redoStacks[projectId] ?: return@withLock false
        if (stack.isEmpty()) return@withLock false
        val next = stack.removeLast()
        val currentMap = fileDao.getFiles(projectId).associate { it.path to it.content }
        undoStacks.getOrPut(projectId) { ArrayDeque() }.addLast(UndoEntry(next.label, currentMap))
        replaceAllFilesLocked(projectId, next.files)
        publishUndoRedoState(projectId)
        true
    }

    suspend fun replaceTasks(projectId: String, tasks: List<TaskItemEntity>) {
        taskDao.deleteTasksForProject(projectId)
        if (tasks.isNotEmpty()) {
            taskDao.upsertTasks(tasks)
        }
    }

    suspend fun updateTaskStatus(projectId: String, taskId: String, newStatus: String) {
        val tasks = taskDao.getTasks(projectId)
        val updated = tasks.map { if (it.id == taskId) it.copy(status = newStatus) else it }
        taskDao.upsertTasks(updated)
    }

    fun parseSnapshotFiles(filesJson: String): List<SnapshotFileItem> {
        val out = mutableListOf<SnapshotFileItem>()
        val arr = runCatching { JSONArray(filesJson) }.getOrNull() ?: return out
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("path")
            val content = obj.optString("content")
            val language = obj.optString("language", PathValidator.inferLanguage(path))
            if (path.isNotBlank()) {
                out.add(SnapshotFileItem(path, content, language))
            }
        }
        return out
    }

    private suspend fun replaceAllFilesLocked(projectId: String, map: Map<String, String>) {
        val now = System.currentTimeMillis()
        fileDao.deleteAllForProject(projectId)
        val entities = map.entries.mapNotNull { (rawPath, content) ->
            val validPath = PathValidator.normalizeAndValidate(rawPath).getOrNull() ?: return@mapNotNull null
            ProjectFileEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                path = validPath,
                content = content,
                language = PathValidator.inferLanguage(validPath),
                updatedAt = now
            )
        }
        fileDao.upsertFiles(entities)
        syncWorkspaceDiskLocked(projectId, entities)
        touchProjectLocked(projectId, now)
    }

    private suspend fun createSnapshotInternal(
        projectId: String,
        name: String,
        message: String,
        isAuto: Boolean,
        isVerifiedWorking: Boolean,
        files: List<ProjectFileEntity>
    ): SnapshotEntity {
        val arr = JSONArray()
        files.sortedBy { it.path }.forEach { f ->
            arr.put(
                JSONObject().apply {
                    put("path", f.path)
                    put("content", f.content)
                    put("language", f.language)
                }
            )
        }
        val snapshot = SnapshotEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            name = name.trim().ifEmpty { "Snapshot" },
            message = message.trim(),
            isAutoSnapshot = isAuto,
            isVerifiedWorking = isVerifiedWorking,
            filesJson = arr.toString(),
            createdAt = System.currentTimeMillis()
        )
        snapshotDao.insertSnapshot(snapshot)
        return snapshot
    }

    private fun pushUndoLocked(projectId: String, label: String, currentFiles: Map<String, String>) {
        val stack = undoStacks.getOrPut(projectId) { ArrayDeque() }
        if (stack.size >= 30) stack.removeFirst()
        stack.addLast(UndoEntry(label, currentFiles))
        redoStacks[projectId]?.clear()
        publishUndoRedoState(projectId)
    }

    private fun publishUndoRedoState(projectId: String) {
        val u = undoStacks[projectId]
        val r = redoStacks[projectId]
        val state = UndoRedoState(
            canUndo = !u.isNullOrEmpty(),
            canRedo = !r.isNullOrEmpty(),
            undoLabel = u?.lastOrNull()?.label,
            redoLabel = r?.lastOrNull()?.label
        )
        _undoRedoStates.value = _undoRedoStates.value.toMutableMap().apply { put(projectId, state) }
    }

    private suspend fun touchProjectLocked(projectId: String, now: Long) {
        val proj = projectDao.getProject(projectId) ?: return
        projectDao.updateProject(proj.copy(updatedAt = now))
    }

    private suspend fun writeFileDiskLocked(projectId: String, relativePath: String, content: String) {
        withContext(Dispatchers.IO) {
            val target = File(getWorkspaceDir(projectId), relativePath)
            target.parentFile?.mkdirs()
            target.writeText(content)
        }
    }

    private suspend fun syncWorkspaceDiskLocked(projectId: String, files: List<ProjectFileEntity>) {
        withContext(Dispatchers.IO) {
            val dir = getWorkspaceDir(projectId)
            dir.deleteRecursively()
            dir.mkdirs()
            files.forEach { f ->
                val target = File(dir, f.path)
                target.parentFile?.mkdirs()
                target.writeText(f.content)
            }
        }
    }

    companion object {
        fun defaultStarterFiles(projectName: String, techStack: TechStack): Map<String, String> {
            val slug = projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "forge-app" }
            return when (techStack) {
                TechStack.HTML_JS -> mapOf(
                    "package.json" to """
                        {
                          "name": "$slug",
                          "version": "1.0.0",
                          "private": true,
                          "scripts": {
                            "dev": "vite",
                            "build": "vite build"
                          },
                          "dependencies": {},
                          "devDependencies": {
                            "vite": "^5.4.0"
                          }
                        }
                    """.trimIndent(),
                    "index.html" to """
                        <!DOCTYPE html>
                        <html lang="en">
                        <head>
                          <meta charset="UTF-8" />
                          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                          <title>$projectName</title>
                          <link rel="stylesheet" href="./styles.css" />
                        </head>
                        <body>
                          <main class="shell">
                            <h1>$projectName</h1>
                            <p>Ready for autonomous ForgeLocal build.</p>
                          </main>
                          <script type="module" src="./app.js"></script>
                        </body>
                        </html>
                    """.trimIndent(),
                    "styles.css" to """
                        :root {
                          color-scheme: dark;
                          --bg: #0b0e14;
                          --surface: #151b26;
                          --accent: #38bdf8;
                          --text: #f8fafc;
                        }
                        * { box-sizing: border-box; margin: 0; padding: 0; }
                        body {
                          font-family: system-ui, -apple-system, sans-serif;
                          background: var(--bg);
                          color: var(--text);
                          min-height: 100vh;
                          display: grid;
                          place-items: center;
                          padding: 24px;
                        }
                        .shell {
                          background: var(--surface);
                          border: 1px solid #263147;
                          border-radius: 16px;
                          padding: 28px;
                          max-width: 480px;
                          width: 100%;
                        }
                        h1 { color: var(--accent); margin-bottom: 8px; }
                    """.trimIndent(),
                    "app.js" to """
                        console.log('$projectName booted');
                    """.trimIndent()
                )
                TechStack.REACT_VITE -> mapOf(
                    "package.json" to """
                        {
                          "name": "$slug",
                          "version": "1.0.0",
                          "private": true,
                          "type": "module",
                          "scripts": {
                            "dev": "vite",
                            "build": "vite build"
                          },
                          "dependencies": {
                            "react": "^18.3.1",
                            "react-dom": "^18.3.1"
                          },
                          "devDependencies": {
                            "vite": "^5.4.0",
                            "@vitejs/plugin-react": "^4.3.0"
                          }
                        }
                    """.trimIndent(),
                    "index.html" to """
                        <!DOCTYPE html>
                        <html lang="en">
                        <head>
                          <meta charset="UTF-8" />
                          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                          <title>$projectName</title>
                        </head>
                        <body>
                          <div id="root"></div>
                          <script type="module" src="./src/main.jsx"></script>
                        </body>
                        </html>
                    """.trimIndent(),
                    "src/main.jsx" to """
                        import React from 'react';
                        import { createRoot } from 'react-dom/client';
                        import App from './App.jsx';
                        import './index.css';

                        createRoot(document.getElementById('root')).render(<App />);
                    """.trimIndent(),
                    "src/App.jsx" to """
                        import React, { useState } from 'react';

                        export default function App() {
                          const [count, setCount] = useState(0);
                          return (
                            <main className="card">
                              <h1>$projectName</h1>
                              <button onClick={() => setCount(c => c + 1)}>
                                Count: {count}
                              </button>
                            </main>
                          );
                        }
                    """.trimIndent(),
                    "src/index.css" to """
                        body {
                          margin: 0;
                          font-family: system-ui, sans-serif;
                          background: #0b0e14;
                          color: #f8fafc;
                          display: grid;
                          place-items: center;
                          min-height: 100vh;
                        }
                        .card {
                          background: #151b26;
                          border: 1px solid #263147;
                          padding: 24px;
                          border-radius: 16px;
                          text-align: center;
                        }
                        button {
                          margin-top: 12px;
                          padding: 10px 18px;
                          border-radius: 10px;
                          border: none;
                          background: #38bdf8;
                          color: #0b0e14;
                          font-weight: 700;
                          cursor: pointer;
                        }
                    """.trimIndent()
                )
                TechStack.ANDROID_COMPOSE -> mapOf(
                    "README.md" to "# $projectName\n\nNative Kotlin + Jetpack Compose project generated by ForgeLocal.",
                    "app/src/main/java/com/example/MainActivity.kt" to """
                        package com.example

                        import android.os.Bundle
                        import androidx.activity.ComponentActivity
                        import androidx.activity.compose.setContent
                        import androidx.compose.material3.MaterialTheme
                        import androidx.compose.material3.Surface
                        import androidx.compose.material3.Text

                        class MainActivity : ComponentActivity() {
                            override fun onCreate(savedInstanceState: Bundle?) {
                                super.onCreate(savedInstanceState)
                                setContent {
                                    MaterialTheme {
                                        Surface {
                                            Text("$projectName")
                                        }
                                    }
                                }
                            }
                        }
                    """.trimIndent()
                )
            }
        }
    }
}
