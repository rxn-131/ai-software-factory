package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.ProjectEntity
import com.example.export.ExportResult
import com.example.export.ExportTarget
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.ExportBottomSheet
import com.example.ui.screens.GlobalFactorySettingsDialog
import com.example.ui.screens.ModelManagerScreen
import com.example.ui.screens.ProjectSettingsDialog
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.ForgeLocalTheme
import com.example.ui.viewmodel.FactoryViewModel
import kotlinx.coroutines.launch

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_WORKSPACE = "workspace/{projectId}"
const val ROUTE_MODELS = "models"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ForgeLocalApp()
        }
    }
}

@Composable
fun ForgeLocalApp(viewModel: FactoryViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val projects by viewModel.filteredProjects.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val runtimeState by viewModel.runtimeState.collectAsStateWithLifecycle()
    val orchestratorState by viewModel.orchestratorState.collectAsStateWithLifecycle()
    val workspaceState by viewModel.workspaceState.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var exportProjectTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var pendingExportTarget by remember { mutableStateOf<Pair<String, ExportTarget>?>(null) }
    var lastExportResult by remember { mutableStateOf<ExportResult?>(null) }
    var settingsProjectTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var showGlobalSettings by remember { mutableStateOf(false) }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importZipProject(uri) { projectId ->
                navController.navigate("workspace/$projectId")
            }
        }
    }

    val importModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalModel(uri)
        }
    }

    val exportSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val pending = pendingExportTarget
        if (uri != null && pending != null) {
            viewModel.exportProjectToUri(pending.first, pending.second, uri) { result ->
                result.onSuccess { res ->
                    lastExportResult = res
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("Saved ${res.fileName}")
                    }
                }.onFailure { err ->
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("Export failed: ${err.message}")
                    }
                }
            }
        }
        pendingExportTarget = null
    }

    LaunchedEffect(workspaceState.statusBanner) {
        workspaceState.statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    ForgeLocalTheme(darkTheme = settings.darkTheme) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_DASHBOARD
                ) {
                    composable(ROUTE_DASHBOARD) {
                        DashboardScreen(
                            projects = projects,
                            searchQuery = searchQuery,
                            runtimeState = runtimeState,
                            onSearchChange = viewModel::updateSearchQuery,
                            onSubmitPrompt = { prompt, stack ->
                                viewModel.createAndOpenProject(
                                    name = "",
                                    description = prompt.take(140),
                                    prompt = prompt,
                                    techStack = stack,
                                    autoRunAgent = true
                                ) { pid ->
                                    navController.navigate("workspace/$pid")
                                }
                            },
                            onCreateBlankProject = { name, stack ->
                                viewModel.createAndOpenProject(
                                    name = name,
                                    description = "Custom ${stack.label} workspace",
                                    prompt = "",
                                    techStack = stack,
                                    autoRunAgent = false
                                ) { pid ->
                                    navController.navigate("workspace/$pid")
                                }
                            },
                            onImportZip = {
                                importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                            },
                            onOpenProject = { pid ->
                                viewModel.openProject(pid)
                                navController.navigate("workspace/$pid")
                            },
                            onRenameProject = viewModel::renameProject,
                            onDuplicateProject = viewModel::duplicateProject,
                            onDeleteProject = viewModel::deleteProject,
                            onExportProject = { proj ->
                                lastExportResult = null
                                exportProjectTarget = proj
                            },
                            onProjectSettings = { proj -> settingsProjectTarget = proj },
                            onOpenModelManager = {
                                viewModel.refreshCompatibility()
                                navController.navigate(ROUTE_MODELS)
                            },
                            onOpenGlobalSettings = { showGlobalSettings = true }
                        )
                    }

                    composable(
                        route = ROUTE_WORKSPACE,
                        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val pid = backStackEntry.arguments?.getString("projectId")
                        LaunchedEffect(pid) {
                            if (pid != null && workspaceState.activeProject?.id != pid) {
                                viewModel.openProject(pid)
                            }
                        }
                        WorkspaceScreen(
                            workspaceState = workspaceState,
                            orchestratorState = orchestratorState,
                            onBack = { navController.popBackStack() },
                            onSelectFile = viewModel::selectFile,
                            onEditorDraftChange = viewModel::updateEditorDraft,
                            onSaveFile = viewModel::saveActiveFile,
                            onCreateFile = viewModel::createNewFile,
                            onRenameFile = viewModel::renameFile,
                            onDeleteFile = viewModel::deleteFile,
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            onRunBuild = viewModel::runBuild,
                            onSubmitAgentPrompt = viewModel::submitAgentPrompt,
                            onInterruptAgent = viewModel::interruptAgent,
                            onResumeAgentWithInstruction = viewModel::resumeAgentWithInstruction,
                            onRunTerminalCommand = viewModel::runTerminalCommand,
                            onCreateSnapshot = viewModel::createManualSnapshot,
                            onInspectSnapshotDiff = viewModel::inspectSnapshotDiff,
                            onCloseSnapshotDiff = viewModel::closeSnapshotDiff,
                            onRestoreSnapshot = viewModel::restoreSnapshot,
                            onClearPreviewErrors = viewModel::clearPreviewRuntimeErrors,
                            onRecordPreviewError = viewModel::recordPreviewRuntimeError,
                            onOpenModels = {
                                viewModel.refreshCompatibility()
                                navController.navigate(ROUTE_MODELS)
                            },
                            onOpenExport = { proj ->
                                lastExportResult = null
                                exportProjectTarget = proj
                            }
                        )
                    }

                    composable(ROUTE_MODELS) {
                        ModelManagerScreen(
                            models = models,
                            runtimeState = runtimeState,
                            defaultServerUrl = settings.localServerUrl,
                            defaultServerModel = settings.localServerModelName,
                            onBack = { navController.popBackStack() },
                            onDownloadModel = viewModel::startModelDownload,
                            onCancelDownload = viewModel::cancelModelDownload,
                            onImportModelFile = {
                                importModelLauncher.launch(arrayOf("*/*"))
                            },
                            onLoadModel = viewModel::loadModel,
                            onUnloadModel = viewModel::unloadModel,
                            onDeleteWeights = viewModel::deleteModelWeights,
                            onConnectLocalServer = viewModel::connectLocalServer
                        )
                    }
                }
            }
        }
    }

    exportProjectTarget?.let { proj ->
        ExportBottomSheet(
            project = proj,
            lastExportResult = lastExportResult,
            onDismiss = { exportProjectTarget = null },
            onSaveZip = { target ->
                pendingExportTarget = proj.id to target
                exportSaveLauncher.launch(viewModel.suggestedExportFileName(proj.name, target))
            },
            onShareZip = { target ->
                viewModel.shareProjectZip(proj.id, target) { intent ->
                    runCatching { context.startActivity(intent) }
                }
            }
        )
    }

    settingsProjectTarget?.let { proj ->
        ProjectSettingsDialog(
            project = proj,
            onDismiss = { settingsProjectTarget = null },
            onSave = { name, desc, stack ->
                viewModel.updateProjectSettings(proj.id, name, desc, stack)
                settingsProjectTarget = null
            }
        )
    }

    if (showGlobalSettings) {
        GlobalFactorySettingsDialog(
            settings = settings,
            onDismiss = { showGlobalSettings = false },
            onSaveRetries = viewModel::setMaxRetries,
            onToggleTheme = viewModel::setDarkTheme
        )
    }
}
