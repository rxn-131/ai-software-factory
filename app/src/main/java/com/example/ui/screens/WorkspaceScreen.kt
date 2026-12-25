package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.ViewSidebar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.OrchestratorState
import com.example.data.local.ProjectEntity
import com.example.data.local.SnapshotEntity
import com.example.data.model.BuildStatus
import com.example.data.model.TechStack
import com.example.ui.components.AgentActivityPane
import com.example.ui.components.CodeEditorPane
import com.example.ui.components.ExplorerVersionsPane
import com.example.ui.components.LivePreviewPane
import com.example.ui.components.SnapshotDiffDialog
import com.example.ui.components.TerminalLogsPane
import com.example.ui.theme.Amber400
import com.example.ui.theme.Coral400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400
import com.example.ui.viewmodel.WorkspaceUiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    workspaceState: WorkspaceUiState,
    orchestratorState: OrchestratorState,
    onBack: () -> Unit,
    onSelectFile: (String) -> Unit,
    onEditorDraftChange: (String) -> Unit,
    onSaveFile: () -> Unit,
    onCreateFile: (String) -> Unit,
    onRenameFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRunBuild: () -> Unit,
    onSubmitAgentPrompt: (String) -> Unit,
    onInterruptAgent: () -> Unit,
    onResumeAgentWithInstruction: (String) -> Unit,
    onRunTerminalCommand: (String) -> Unit,
    onCreateSnapshot: (String, String) -> Unit,
    onInspectSnapshotDiff: (SnapshotEntity) -> Unit,
    onCloseSnapshotDiff: () -> Unit,
    onRestoreSnapshot: (String) -> Unit,
    onClearPreviewErrors: () -> Unit,
    onRecordPreviewError: (String) -> Unit,
    onOpenModels: () -> Unit,
    onOpenExport: (ProjectEntity) -> Unit
) {
    BackHandler(onBack = onBack)

    val project = workspaceState.activeProject
    val buildStatus = runCatching {
        BuildStatus.valueOf(project?.buildStatus ?: BuildStatus.IDLE.name)
    }.getOrDefault(BuildStatus.IDLE)
    val statusColor = when (buildStatus) {
        BuildStatus.SUCCESS -> Emerald400
        BuildStatus.FAILED -> Coral400
        BuildStatus.BUILDING -> Amber400
        BuildStatus.IDLE -> Cyan400
    }
    val isAndroidStack = runCatching {
        TechStack.valueOf(project?.techStack ?: "")
    }.getOrNull() == TechStack.ANDROID_COMPOSE
    // For Android Compose projects, on-device "build" is a static syntax check only —
    // there is no Gradle/Kotlin compiler on-device, so it never produces a real APK.
    val statusLabel = if (isAndroidStack) {
        when (buildStatus) {
            BuildStatus.SUCCESS -> "Validated (no APK)"
            BuildStatus.BUILDING -> "Validating…"
            BuildStatus.FAILED -> "Validation Failed"
            BuildStatus.IDLE -> buildStatus.label
        }
    } else {
        buildStatus.label
    }

    var centerTab by remember { mutableIntStateOf(0) } // 0=Editor, 1=Preview, 2=Terminal/Logs
    var compactTab by remember { mutableIntStateOf(0) } // 0=Editor, 1=Preview, 2=Terminal, 3=Agents
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    var showLeftSidebar by remember { mutableStateOf(true) }
    var showRightSidebar by remember { mutableStateOf(true) }
    var leftWidthDp by remember { mutableFloatStateOf(240f) }
    var rightWidthDp by remember { mutableFloatStateOf(300f) }
    val density = LocalDensity.current

    val explorerContent: @Composable () -> Unit = {
        ExplorerVersionsPane(
            files = workspaceState.files,
            selectedFilePath = workspaceState.selectedFilePath,
            snapshots = workspaceState.snapshots,
            onSelectFile = {
                onSelectFile(it)
                coroutineScope.launch { drawerState.close() }
            },
            onCreateFile = onCreateFile,
            onRenameFile = onRenameFile,
            onDeleteFile = onDeleteFile,
            onCreateSnapshot = onCreateSnapshot,
            onInspectDiff = onInspectSnapshotDiff,
            onRestoreSnapshot = onRestoreSnapshot,
            onOpenModels = onOpenModels
        )
    }

    val agentContent: @Composable () -> Unit = {
        AgentActivityPane(
            orchestratorState = orchestratorState,
            tasks = workspaceState.tasks,
            onSubmitPrompt = onSubmitAgentPrompt,
            onInterrupt = onInterruptAgent,
            onResumeWithInstruction = onResumeAgentWithInstruction,
            onOpenModels = onOpenModels
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 900.dp

        val scaffoldBody: @Composable () -> Unit = {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    project?.name ?: "Workspace",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = statusColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        statusLabel,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("workspace_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Dashboard")
                            }
                        },
                        actions = {
                            if (isExpanded) {
                                IconButton(
                                    onClick = { showLeftSidebar = !showLeftSidebar },
                                    modifier = Modifier.testTag("toggle_left_sidebar")
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = "Toggle Explorer")
                                }
                                IconButton(
                                    onClick = { showRightSidebar = !showRightSidebar },
                                    modifier = Modifier.testTag("toggle_right_sidebar")
                                ) {
                                    Icon(Icons.Outlined.ViewSidebar, contentDescription = "Toggle Agents")
                                }
                            } else {
                                IconButton(
                                    onClick = { coroutineScope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open_explorer_drawer")
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = "Open Files & Versions")
                                }
                            }
                            IconButton(
                                onClick = onRunBuild,
                                modifier = Modifier.testTag("topbar_build_button")
                            ) {
                                Icon(
                                    Icons.Outlined.PlayArrow,
                                    contentDescription = if (isAndroidStack)
                                        "Run static validation (does not produce an APK)"
                                    else
                                        "Run Build",
                                    tint = Emerald400
                                )
                            }
                            if (project != null) {
                                IconButton(
                                    onClick = { onOpenExport(project) },
                                    modifier = Modifier.testTag("topbar_export_button")
                                ) {
                                    Icon(Icons.Outlined.FolderZip, contentDescription = "Export Project", tint = Cyan400)
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    )
                },
                bottomBar = {
                    if (!isExpanded) {
                        NavigationBar(modifier = Modifier.navigationBarsPadding()) {
                            NavigationBarItem(
                                selected = compactTab == 0,
                                onClick = { compactTab = 0 },
                                icon = { Icon(Icons.Outlined.Code, contentDescription = null) },
                                label = { Text("Editor") }
                            )
                            NavigationBarItem(
                                selected = compactTab == 1,
                                onClick = { compactTab = 1 },
                                icon = { Icon(Icons.Outlined.Preview, contentDescription = null) },
                                label = { Text("Preview") }
                            )
                            NavigationBarItem(
                                selected = compactTab == 2,
                                onClick = { compactTab = 2 },
                                icon = { Icon(Icons.Outlined.Terminal, contentDescription = null) },
                                label = { Text("Terminal") }
                            )
                            NavigationBarItem(
                                selected = compactTab == 3,
                                onClick = { compactTab = 3 },
                                icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                                label = { Text("Agents") }
                            )
                        }
                    }
                }
            ) { padding ->
                if (isExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        if (showLeftSidebar) {
                            Box(
                                modifier = Modifier
                                    .width(leftWidthDp.dp)
                                    .fillMaxHeight()
                            ) {
                                explorerContent()
                            }
                            ResizableSplitter { deltaPx ->
                                val deltaDp = with(density) { deltaPx.toDp().value }
                                leftWidthDp = (leftWidthDp + deltaDp).coerceIn(180f, 360f)
                            }
                        }

                        // Central IDE Area
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            TabRow(
                                selectedTabIndex = centerTab,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Tab(
                                    selected = centerTab == 0,
                                    onClick = { centerTab = 0 },
                                    text = { Text("Code Editor") }
                                )
                                Tab(
                                    selected = centerTab == 1,
                                    onClick = { centerTab = 1 },
                                    text = { Text("Live Preview") }
                                )
                                Tab(
                                    selected = centerTab == 2,
                                    onClick = { centerTab = 2 },
                                    text = { Text("Terminal & Build Logs") }
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                when (centerTab) {
                                    0 -> CodeEditorPane(
                                        selectedFilePath = workspaceState.selectedFilePath,
                                        content = workspaceState.editorDraftContent,
                                        hasUnsavedEdits = workspaceState.hasUnsavedEdits,
                                        undoRedoState = workspaceState.undoRedoState,
                                        onContentChange = onEditorDraftChange,
                                        onSave = onSaveFile,
                                        onUndo = onUndo,
                                        onRedo = onRedo,
                                        onBuild = onRunBuild
                                    )
                                    1 -> LivePreviewPane(
                                        compiledHtml = orchestratorState.compiledPreviewHtml,
                                        runtimeErrors = workspaceState.previewRuntimeErrors,
                                        onClearRuntimeErrors = onClearPreviewErrors,
                                        onRuntimeError = onRecordPreviewError,
                                        onRebuildRequest = onRunBuild
                                    )
                                    else -> TerminalLogsPane(
                                        terminalEntries = workspaceState.terminalEntries,
                                        buildLogs = orchestratorState.buildLogs,
                                        onRunCommand = onRunTerminalCommand
                                    )
                                }
                            }
                        }

                        if (showRightSidebar) {
                            ResizableSplitter { deltaPx ->
                                val deltaDp = with(density) { deltaPx.toDp().value }
                                rightWidthDp = (rightWidthDp - deltaDp).coerceIn(220f, 420f)
                            }
                            Box(
                                modifier = Modifier
                                    .width(rightWidthDp.dp)
                                    .fillMaxHeight()
                            ) {
                                agentContent()
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        when (compactTab) {
                            0 -> CodeEditorPane(
                                selectedFilePath = workspaceState.selectedFilePath,
                                content = workspaceState.editorDraftContent,
                                hasUnsavedEdits = workspaceState.hasUnsavedEdits,
                                undoRedoState = workspaceState.undoRedoState,
                                onContentChange = onEditorDraftChange,
                                onSave = onSaveFile,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                onBuild = onRunBuild
                            )
                            1 -> LivePreviewPane(
                                compiledHtml = orchestratorState.compiledPreviewHtml,
                                runtimeErrors = workspaceState.previewRuntimeErrors,
                                onClearRuntimeErrors = onClearPreviewErrors,
                                onRuntimeError = onRecordPreviewError,
                                onRebuildRequest = onRunBuild
                            )
                            2 -> TerminalLogsPane(
                                terminalEntries = workspaceState.terminalEntries,
                                buildLogs = orchestratorState.buildLogs,
                                onRunCommand = onRunTerminalCommand
                            )
                            else -> agentContent()
                        }
                    }
                }
            }
        }

        if (isExpanded) {
            scaffoldBody()
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                        explorerContent()
                    }
                },
                content = scaffoldBody
            )
        }
    }

    workspaceState.selectedDiffSnapshot?.let { snap ->
        SnapshotDiffDialog(
            snapshot = snap,
            diffs = workspaceState.computedDiffs,
            onDismiss = onCloseSnapshotDiff,
            onRestore = { onRestoreSnapshot(snap.id) }
        )
    }
}

@Composable
private fun ResizableSplitter(onDragDeltaPx: (Float) -> Unit) {
    Box(
        modifier = Modifier
            .width(6.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    onDragDeltaPx(dragAmount)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        VerticalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
