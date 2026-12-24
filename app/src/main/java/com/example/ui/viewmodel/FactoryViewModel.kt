package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ForgeLocalApplication
import com.example.ai.ActiveRuntimeState
import com.example.ai.OrchestratorState
import com.example.data.local.FactorySettings
import com.example.data.local.LocalModelEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.ProjectFileEntity
import com.example.data.local.SnapshotEntity
import com.example.data.local.TaskItemEntity
import com.example.data.model.FileDiff
import com.example.data.model.LlmBackendType
import com.example.data.model.TechStack
import com.example.data.model.TerminalEntry
import com.example.data.model.TerminalStream
import com.example.data.model.UndoRedoState
import com.example.data.version.DiffEngine
import com.example.export.ExportResult
import com.example.export.ExportTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class WorkspaceUiState(
    val activeProject: ProjectEntity? = null,
    val files: List<ProjectFileEntity> = emptyList(),
    val selectedFilePath: String? = null,
    val editorDraftContent: String = "",
    val hasUnsavedEdits: Boolean = false,
    val snapshots: List<SnapshotEntity> = emptyList(),
    val selectedDiffSnapshot: SnapshotEntity? = null,
    val computedDiffs: List<FileDiff> = emptyList(),
    val tasks: List<TaskItemEntity> = emptyList(),
    val terminalEntries: List<TerminalEntry> = emptyList(),
    val previewRuntimeErrors: List<String> = emptyList(),
    val undoRedoState: UndoRedoState = UndoRedoState(),
    val statusBanner: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class FactoryViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as ForgeLocalApplication).container
    private val projectRepo = container.projectRepository
    private val modelManager = container.modelManager
    private val orchestrator = container.orchestrator
    private val terminalEngine = container.terminalEngine
    private val exportManager = container.exportManager
    private val preferences = container.preferences

    val settings: StateFlow<FactorySettings> = preferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FactorySettings())

    val allProjects: StateFlow<List<ProjectEntity>> = projectRepo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val models: StateFlow<List<LocalModelEntity>> = modelManager.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val runtimeState: StateFlow<ActiveRuntimeState> = modelManager.runtimeState
    val orchestratorState: StateFlow<OrchestratorState> = orchestrator.state

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val filteredProjects: StateFlow<List<ProjectEntity>> = combine(allProjects, _searchQuery) { list, q ->
        val query = q.trim().lowercase()
        if (query.isEmpty()) list
        else list.filter {
            it.name.lowercase().contains(query) ||
                it.description.lowercase().contains(query) ||
                it.techStack.lowercase().contains(query)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeProjectId = MutableStateFlow<String?>(null)
    private val _workspaceLocalState = MutableStateFlow(WorkspaceUiState())

    private val activeProjectFlow = _activeProjectId.flatMapLatest { id ->
        if (id == null) flowOf(null) else projectRepo.observeProject(id)
    }
    private val activeFilesFlow = _activeProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else projectRepo.observeFiles(id)
    }
    private val activeSnapshotsFlow = _activeProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else projectRepo.observeSnapshots(id)
    }
    private val activeTasksFlow = _activeProjectId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else projectRepo.observeTasks(id)
    }

    val workspaceState: StateFlow<WorkspaceUiState> = combine(
        activeProjectFlow,
        activeFilesFlow,
        activeSnapshotsFlow,
        activeTasksFlow,
        projectRepo.undoRedoStates,
        _workspaceLocalState
    ) { arr ->
        val project = arr[0] as ProjectEntity?
        @Suppress("UNCHECKED_CAST")
        val files = arr[1] as List<ProjectFileEntity>
        @Suppress("UNCHECKED_CAST")
        val snapshots = arr[2] as List<SnapshotEntity>
        @Suppress("UNCHECKED_CAST")
        val tasks = arr[3] as List<TaskItemEntity>
        @Suppress("UNCHECKED_CAST")
        val undoMap = arr[4] as Map<String, UndoRedoState>
        val local = arr[5] as WorkspaceUiState

        val selectedPath = when {
            local.selectedFilePath != null && files.any { it.path == local.selectedFilePath } -> local.selectedFilePath
            else -> files.firstOrNull { it.path == "index.html" }?.path
                ?: files.firstOrNull { it.path.endsWith(".kt") || it.path.endsWith(".jsx") || it.path.endsWith(".js") }?.path
                ?: files.firstOrNull()?.path
        }
        val selectedFile = files.firstOrNull { it.path == selectedPath }
        val draft = if (local.hasUnsavedEdits && selectedPath == local.selectedFilePath) {
            local.editorDraftContent
        } else {
            selectedFile?.content.orEmpty()
        }

        local.copy(
            activeProject = project,
            files = files,
            selectedFilePath = selectedPath,
            editorDraftContent = draft,
            snapshots = snapshots,
            tasks = tasks,
            undoRedoState = project?.id?.let { undoMap[it] } ?: UndoRedoState()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WorkspaceUiState())

    init {
        viewModelScope.launch {
            modelManager.restoreLastModelIfAvailable()
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openProject(projectId: String) {
        _activeProjectId.value = projectId
        _workspaceLocalState.update {
            WorkspaceUiState(
                terminalEntries = listOf(
                    TerminalEntry(
                        id = UUID.randomUUID().toString(),
                        timestamp = System.currentTimeMillis(),
                        stream = TerminalStream.SYSTEM,
                        text = "ForgeLocal isolated sandbox attached. Type 'help' for permitted commands."
                    )
                )
            )
        }
        orchestrator.runManualBuildAndVerify(projectId)
    }

    fun createAndOpenProject(
        name: String,
        description: String,
        prompt: String,
        techStack: TechStack,
        autoRunAgent: Boolean,
        onOpened: (String) -> Unit
    ) {
        viewModelScope.launch {
            val cleanName = name.trim().ifEmpty {
                prompt.trim().split(Regex("\\s+")).take(3).joinToString(" ").ifEmpty { "New Forge App" }
            }
            val project = projectRepo.createProject(
                name = cleanName,
                description = description.ifBlank { prompt.take(140) },
                prompt = prompt,
                techStack = techStack
            )
            openProject(project.id)
            onOpened(project.id)
            if (autoRunAgent && prompt.isNotBlank()) {
                orchestrator.startAutonomousDevelopment(project.id, prompt)
            }
        }
    }

    fun renameProject(projectId: String, newName: String) {
        viewModelScope.launch { projectRepo.renameProject(projectId, newName) }
    }

    fun duplicateProject(projectId: String) {
        viewModelScope.launch { projectRepo.duplicateProject(projectId) }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectRepo.deleteProject(projectId)
            if (_activeProjectId.value == projectId) {
                _activeProjectId.value = null
            }
        }
    }

    fun updateProjectSettings(projectId: String, name: String, description: String, stack: TechStack) {
        viewModelScope.launch { projectRepo.updateProjectSettings(projectId, name, description, stack) }
    }

    fun selectFile(path: String) {
        val file = workspaceState.value.files.firstOrNull { it.path == path }
        _workspaceLocalState.update {
            it.copy(
                selectedFilePath = path,
                editorDraftContent = file?.content.orEmpty(),
                hasUnsavedEdits = false
            )
        }
    }

    fun updateEditorDraft(newText: String) {
        _workspaceLocalState.update {
            it.copy(editorDraftContent = newText, hasUnsavedEdits = true)
        }
    }

    fun saveActiveFile() {
        val state = workspaceState.value
        val pid = state.activeProject?.id ?: return
        val path = state.selectedFilePath ?: return
        viewModelScope.launch {
            projectRepo.writeFile(pid, path, state.editorDraftContent, recordUndo = true, undoLabel = "Edit $path")
                .onSuccess {
                    _workspaceLocalState.update { it.copy(hasUnsavedEdits = false, statusBanner = "Saved $path") }
                }
                .onFailure { err ->
                    _workspaceLocalState.update { it.copy(statusBanner = err.message) }
                }
        }
    }

    fun createNewFile(rawPath: String) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            projectRepo.writeFile(pid, rawPath, "", recordUndo = true, undoLabel = "Create $rawPath")
                .onSuccess { file ->
                    selectFile(file.path)
                    _workspaceLocalState.update { it.copy(statusBanner = "Created ${file.path}") }
                }
                .onFailure { err ->
                    _workspaceLocalState.update { it.copy(statusBanner = err.message) }
                }
        }
    }

    fun renameFile(oldPath: String, newPath: String) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            projectRepo.renameFile(pid, oldPath, newPath)
                .onSuccess {
                    if (workspaceState.value.selectedFilePath == oldPath) {
                        selectFile(newPath.trim())
                    }
                    _workspaceLocalState.update { it.copy(statusBanner = "Renamed to $newPath") }
                }
                .onFailure { err ->
                    _workspaceLocalState.update { it.copy(statusBanner = err.message) }
                }
        }
    }

    fun deleteFile(path: String) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            projectRepo.deleteFile(pid, path)
                .onSuccess { _workspaceLocalState.update { it.copy(statusBanner = "Deleted $path") } }
                .onFailure { err -> _workspaceLocalState.update { it.copy(statusBanner = err.message) } }
        }
    }

    fun undo() {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            if (projectRepo.undo(pid)) {
                _workspaceLocalState.update { it.copy(hasUnsavedEdits = false, statusBanner = "Undid last change") }
                orchestrator.runManualBuildAndVerify(pid)
            }
        }
    }

    fun redo() {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            if (projectRepo.redo(pid)) {
                _workspaceLocalState.update { it.copy(hasUnsavedEdits = false, statusBanner = "Redid change") }
                orchestrator.runManualBuildAndVerify(pid)
            }
        }
    }

    fun createManualSnapshot(name: String, message: String) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            projectRepo.createSnapshot(pid, name, message, isAuto = false)
            _workspaceLocalState.update { it.copy(statusBanner = "Saved version '$name'") }
        }
    }

    fun inspectSnapshotDiff(snapshot: SnapshotEntity) {
        val currentMap = workspaceState.value.files.associate { it.path to it.content }
        val snapMap = projectRepo.parseSnapshotFiles(snapshot.filesJson).associate { it.path to it.content }
        val diffs = DiffEngine.computeProjectDiff(snapMap, currentMap)
        _workspaceLocalState.update {
            it.copy(selectedDiffSnapshot = snapshot, computedDiffs = diffs)
        }
    }

    fun closeSnapshotDiff() {
        _workspaceLocalState.update { it.copy(selectedDiffSnapshot = null, computedDiffs = emptyList()) }
    }

    fun restoreSnapshot(snapshotId: String) {
        val pid = _activeProjectId.value ?: return
        viewModelScope.launch {
            projectRepo.restoreSnapshot(pid, snapshotId)
                .onSuccess {
                    _workspaceLocalState.update {
                        it.copy(
                            hasUnsavedEdits = false,
                            selectedDiffSnapshot = null,
                            computedDiffs = emptyList(),
                            statusBanner = "Restored snapshot (previous state preserved)"
                        )
                    }
                    orchestrator.runManualBuildAndVerify(pid)
                }
        }
    }

    fun runBuild() {
        val pid = _activeProjectId.value ?: return
        if (workspaceState.value.hasUnsavedEdits) saveActiveFile()
        orchestrator.runManualBuildAndVerify(pid)
    }

    fun submitAgentPrompt(prompt: String) {
        val pid = _activeProjectId.value ?: return
        orchestrator.startAutonomousDevelopment(pid, prompt)
    }

    fun interruptAgent() = orchestrator.interruptExecution()

    fun resumeAgentWithInstruction(instruction: String) {
        val pid = _activeProjectId.value ?: return
        orchestrator.resumeWithInstruction(pid, instruction)
    }

    fun clearAgentBlocker() = orchestrator.clearBlocker()

    fun runTerminalCommand(command: String) {
        val pid = _activeProjectId.value ?: return
        if (command.trim() == "clear") {
            _workspaceLocalState.update { it.copy(terminalEntries = emptyList()) }
            return
        }
        viewModelScope.launch {
            val out = terminalEngine.executeCommand(pid, command) { compiledHtml ->
                if (compiledHtml != null) {
                    orchestrator.setCompiledPreviewHtml(compiledHtml)
                }
            }
            _workspaceLocalState.update {
                it.copy(terminalEntries = (it.terminalEntries + out).takeLast(150))
            }
        }
    }

    fun clearPreviewRuntimeErrors() {
        _workspaceLocalState.update { it.copy(previewRuntimeErrors = emptyList()) }
    }

    fun recordPreviewRuntimeError(err: String) {
        _workspaceLocalState.update {
            if (err in it.previewRuntimeErrors) it
            else it.copy(previewRuntimeErrors = (it.previewRuntimeErrors + err).takeLast(20))
        }
    }

    // Model Manager actions
    fun startModelDownload(modelId: String) = modelManager.startDownload(modelId)
    fun cancelModelDownload(modelId: String) = modelManager.cancelDownload(modelId)

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            modelManager.importLocalModelFile(uri)
                .onSuccess { entity ->
                    _workspaceLocalState.update { it.copy(statusBanner = "Imported ${entity.displayName}") }
                }
                .onFailure { err ->
                    _workspaceLocalState.update { it.copy(statusBanner = err.message) }
                }
        }
    }

    fun deleteModelWeights(modelId: String) {
        viewModelScope.launch { modelManager.deleteLocalWeights(modelId) }
    }

    fun loadModel(modelId: String, backend: LlmBackendType) {
        viewModelScope.launch {
            modelManager.loadLiteRtModel(modelId, backend)
        }
    }

    fun unloadModel() {
        viewModelScope.launch { modelManager.unloadActiveModel() }
    }

    fun connectLocalServer(url: String, modelName: String) {
        viewModelScope.launch { modelManager.connectLocalServer(url, modelName) }
    }

    fun refreshCompatibility() {
        modelManager.refreshDeviceCompatibility()
    }

    fun setMaxRetries(retries: Int) {
        viewModelScope.launch { preferences.setMaxRetryCount(retries) }
    }

    fun setDarkTheme(dark: Boolean) {
        viewModelScope.launch { preferences.setDarkTheme(dark) }
    }

    // Import & Export actions
    fun importZipProject(uri: Uri, onImported: (String) -> Unit) {
        viewModelScope.launch {
            exportManager.importZipProject(uri)
                .onSuccess { proj ->
                    openProject(proj.id)
                    onImported(proj.id)
                }
                .onFailure { err ->
                    _workspaceLocalState.update { it.copy(statusBanner = "Import failed: ${err.message}") }
                }
        }
    }

    fun exportProjectToUri(projectId: String, target: ExportTarget, uri: Uri, onResult: (Result<ExportResult>) -> Unit) {
        viewModelScope.launch {
            val res = exportManager.exportToUri(projectId, target, uri)
            onResult(res)
        }
    }

    fun shareProjectZip(projectId: String, target: ExportTarget, onShareIntent: (Intent) -> Unit) {
        viewModelScope.launch {
            exportManager.createShareableZip(projectId, target).onSuccess { (file, _) ->
                val app = getApplication<ForgeLocalApplication>()
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                onShareIntent(Intent.createChooser(intent, "Share ${file.name}"))
            }
        }
    }

    fun suggestedExportFileName(projectName: String, target: ExportTarget): String {
        return exportManager.suggestedFileName(projectName, target)
    }

    fun clearStatusBanner() {
        _workspaceLocalState.update { it.copy(statusBanner = null) }
    }
}
