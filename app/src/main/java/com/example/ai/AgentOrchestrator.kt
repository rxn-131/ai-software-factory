package com.example.ai

import com.example.data.local.FactoryPreferences
import com.example.data.local.TaskItemEntity
import com.example.data.model.AgentActivityLog
import com.example.data.model.AgentRole
import com.example.data.model.BuildStatus
import com.example.data.model.DiagnosticIssue
import com.example.data.model.IssueSeverity
import com.example.data.model.TaskStatus
import com.example.data.model.TechStack
import com.example.data.repository.ProjectRepository
import com.example.engine.IsolatedPreviewVerifier
import com.example.engine.PackageRegistryEngine
import com.example.engine.ProjectBuildEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class OrchestratorState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val currentPhase: String = "IDLE",
    val activeAgent: AgentRole = AgentRole.ORCHESTRATOR,
    val understanding: String = "",
    val planSummary: String = "",
    val streamingTokenPreview: String = "",
    val activityLogs: List<AgentActivityLog> = emptyList(),
    val buildLogs: List<String> = emptyList(),
    val diagnostics: List<DiagnosticIssue> = emptyList(),
    val compiledPreviewHtml: String? = null,
    val retryAttempt: Int = 0,
    val maxRetries: Int = 3,
    val requiresModelSetup: Boolean = false,
    val blockerMessage: String? = null
)

/**
 * Coordinates Planner, Developer, Package Manager, Build, Debugger, and QA agents
 * over a shared workspace context and serialized file operations.
 */
class AgentOrchestrator(
    private val projectRepository: ProjectRepository,
    private val modelManager: ModelManagerRepository,
    private val previewVerifier: IsolatedPreviewVerifier,
    private val preferences: FactoryPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(OrchestratorState())
    val state: StateFlow<OrchestratorState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var pausedContextProjectId: String? = null
    private var pausedContextPrompt: String? = null

    fun clearBlocker() {
        _state.update { it.copy(requiresModelSetup = false, blockerMessage = null) }
    }

    fun setCompiledPreviewHtml(html: String?) {
        _state.update { it.copy(compiledPreviewHtml = html) }
    }

    fun runManualBuildAndVerify(projectId: String) {
        if (_state.value.isRunning) return
        scope.launch {
            val project = projectRepository.getProject(projectId) ?: return@launch
            val stack = runCatching { TechStack.valueOf(project.techStack) }.getOrDefault(TechStack.HTML_JS)
            val files = projectRepository.getFiles(projectId)

            _state.update {
                it.copy(
                    isRunning = true,
                    currentPhase = "BUILD & VERIFY",
                    activeAgent = AgentRole.BUILDER,
                    blockerMessage = null
                )
            }
            val buildVerb = if (stack == TechStack.ANDROID_COMPOSE) "Validating" else "Building"
            projectRepository.updateBuildStatus(projectId, BuildStatus.BUILDING, "$buildVerb project...")
            logActivity(
                AgentRole.BUILDER,
                "BUILD",
                if (stack == TechStack.ANDROID_COMPOSE)
                    "Running static Kotlin/Compose checks in isolated sandbox (not a real compile)..."
                else
                    "Compiling project files in isolated sandbox..."
            )

            val build = ProjectBuildEngine.buildProject(project.name, stack, files)
            _state.update {
                it.copy(
                    buildLogs = build.logs,
                    diagnostics = build.diagnostics,
                    compiledPreviewHtml = build.compiledPreviewHtml
                )
            }

            if (build.success && build.compiledPreviewHtml != null) {
                logActivity(AgentRole.QA, "TEST", "Running headless WebView DOM & runtime checks...")
                val qa = previewVerifier.verify(build.compiledPreviewHtml)
                val allLogs = build.logs + listOf("[qa] ${qa.domSummary}") + qa.runtimeErrors.map { "[qa-error] $it" }
                if (qa.passed) {
                    projectRepository.updateBuildStatus(projectId, BuildStatus.SUCCESS, "Build & QA passed")
                    logActivity(AgentRole.QA, "DONE", "Build & interactive verification passed.", qa.domSummary)
                } else {
                    val qaDiagnostics = qa.runtimeErrors.map {
                        DiagnosticIssue(UUID.randomUUID().toString(), IssueSeverity.ERROR, null, null, it, "qa-runtime")
                    }
                    projectRepository.updateBuildStatus(projectId, BuildStatus.FAILED, "Runtime errors detected by QA")
                    _state.update { it.copy(buildLogs = allLogs, diagnostics = build.diagnostics + qaDiagnostics) }
                    logActivity(AgentRole.QA, "FAILED", "Runtime verification found ${qa.runtimeErrors.size} issue(s).", isError = true)
                }
            } else if (build.success) {
                val statusMsg = if (stack == TechStack.ANDROID_COMPOSE)
                    "Static validation passed (not a compiled APK)"
                else
                    "Static validation passed"
                projectRepository.updateBuildStatus(projectId, BuildStatus.SUCCESS, statusMsg)
                logActivity(
                    AgentRole.BUILDER,
                    "DONE",
                    if (stack == TechStack.ANDROID_COMPOSE)
                        "Build validation passed. Export the project and run Gradle (locally or via CI, e.g. GitHub Actions) to produce a real APK."
                    else
                        "Build validation passed."
                )
            } else {
                projectRepository.updateBuildStatus(projectId, BuildStatus.FAILED, "Build failed (${build.diagnostics.size} errors)")
                logActivity(AgentRole.BUILDER, "FAILED", "Build failed with ${build.diagnostics.size} diagnostic(s).", isError = true)
            }

            _state.update { it.copy(isRunning = false, currentPhase = "IDLE", activeAgent = AgentRole.ORCHESTRATOR) }
        }
    }

    fun startAutonomousDevelopment(projectId: String, userPrompt: String) {
        val adapter = modelManager.getCurrentAdapter()
        if (adapter == null || !adapter.isLoaded) {
            _state.update {
                it.copy(
                    requiresModelSetup = true,
                    blockerMessage = "No local LLM runtime is loaded. Download Qwen3-0.6B, import a .litertlm file, or connect a local LAN model server in Model Manager."
                )
            }
            return
        }

        activeJob?.cancel()
        pausedContextProjectId = projectId
        pausedContextPrompt = userPrompt

        activeJob = scope.launch {
            val settings = preferences.settings.first()
            val maxRetries = settings.maxRetryCount
            _state.update {
                it.copy(
                    isRunning = true,
                    isPaused = false,
                    requiresModelSetup = false,
                    blockerMessage = null,
                    retryAttempt = 0,
                    maxRetries = maxRetries,
                    currentPhase = "PLAN",
                    activeAgent = AgentRole.PLANNER
                )
            }

            try {
                val project = projectRepository.getProject(projectId)
                    ?: throw IllegalStateException("Project not found")
                val initialFiles = projectRepository.getFiles(projectId)

                // Protect existing project state before autonomous execution
                if (initialFiles.isNotEmpty()) {
                    projectRepository.createSnapshot(
                        projectId = projectId,
                        name = "Pre-Agent Safety Snapshot",
                        message = "Auto-saved before running prompt: ${userPrompt.take(60)}",
                        isAuto = true,
                        isVerifiedWorking = project.buildStatus == BuildStatus.SUCCESS.name
                    )
                }

                // 1. PLANNER AGENT
                logActivity(AgentRole.PLANNER, "PLAN", "Analyzing requirements & building development roadmap...")
                val planJson = invokeLlmForText(
                    adapter = adapter,
                    systemPrompt = """
                        You are the Planner Agent of an autonomous software factory.
                        Analyze the user's request and respond ONLY with valid JSON:
                        {
                          "understanding": "1-2 sentences summarizing requirements",
                          "techStack": "HTML_JS",
                          "planSummary": "Concise architectural plan",
                          "tasks": [
                            {"title": "Short task title", "description": "Details", "agent": "DEVELOPER"}
                          ]
                        }
                        Choose HTML_JS unless React/Vite or Kotlin Compose is explicitly required. Include 3-6 focused tasks.
                    """.trimIndent(),
                    userPrompt = "User prompt: $userPrompt\nExisting files: ${initialFiles.joinToString { it.path }}"
                )

                val parsedPlan = parsePlanJson(planJson, userPrompt)
                val stack = parsedPlan.techStack
                projectRepository.updateProjectSettings(projectId, project.name, parsedPlan.understanding, stack)

                val taskEntities = parsedPlan.tasks.mapIndexed { idx, t ->
                    TaskItemEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        title = t.title,
                        description = t.description,
                        assignedAgent = t.agent,
                        status = if (idx == 0) TaskStatus.IN_PROGRESS.name else TaskStatus.PENDING.name,
                        orderIndex = idx
                    )
                }
                projectRepository.replaceTasks(projectId, taskEntities)
                _state.update {
                    it.copy(
                        understanding = parsedPlan.understanding,
                        planSummary = parsedPlan.planSummary
                    )
                }
                logActivity(AgentRole.PLANNER, "PLAN", "Created ${taskEntities.size}-step roadmap (${stack.label}).", parsedPlan.planSummary)

                // 2. DEVELOPER AGENT
                _state.update { it.copy(currentPhase = "CODE", activeAgent = AgentRole.DEVELOPER) }
                logActivity(AgentRole.DEVELOPER, "CODE", "Generating complete project source files...")

                val devResponse = invokeLlmForText(
                    adapter = adapter,
                    systemPrompt = """
                        You are the Developer Agent. Generate complete, production-quality, responsive code with zero placeholders or TODOs.
                        Output every file using exact blocks:
                        ===FILE: relative/path.ext===
                        <complete file content>
                        ===END_FILE===
                        For HTML_JS projects, include index.html, styles.css, app.js, and package.json.
                        Ensure clean dark/modern UI, accessible labels, and error-free JavaScript.
                    """.trimIndent(),
                    userPrompt = """
                        Project: ${project.name}
                        Requirements: $userPrompt
                        Plan: ${parsedPlan.planSummary}
                        Existing files:
                        ${initialFiles.joinToString("\n") { "--- ${it.path} ---\n${it.content.take(800)}" }}
                    """.trimIndent()
                )

                val generatedFiles = parseFileBlocks(devResponse)
                if (generatedFiles.isEmpty()) {
                    throw IllegalStateException(
                        "Local model did not emit valid ===FILE: path=== blocks. Try a clearer prompt or switch to a larger model (e.g. Gemma 4 E2B)."
                    )
                }

                projectRepository.applyBatchFiles(
                    projectId = projectId,
                    filesToWrite = generatedFiles,
                    undoLabel = "AI Developer code generation",
                    autoSnapshotBefore = false
                ).getOrThrow()

                taskEntities.filter { it.assignedAgent == AgentRole.DEVELOPER.name }.forEach {
                    projectRepository.updateTaskStatus(projectId, it.id, TaskStatus.DONE.name)
                }
                logActivity(
                    AgentRole.DEVELOPER,
                    "CODE",
                    "Wrote ${generatedFiles.size} file(s): ${generatedFiles.keys.joinToString(", ")}"
                )

                // 3. PACKAGE MANAGER AGENT
                _state.update { it.copy(currentPhase = "INSTALL", activeAgent = AgentRole.PACKAGE_MANAGER) }
                logActivity(AgentRole.PACKAGE_MANAGER, "INSTALL", "Inspecting imports & resolving dependencies...")
                val postDevFiles = projectRepository.getFiles(projectId)
                val pkgResult = PackageRegistryEngine.inspectAndInstall(postDevFiles)
                projectRepository.applyBatchFiles(
                    projectId = projectId,
                    filesToWrite = mapOf(
                        "package.json" to pkgResult.updatedPackageJson,
                        "package-lock.json" to pkgResult.generatedLockfileJson
                    ),
                    undoLabel = "Package Manager dependency sync",
                    autoSnapshotBefore = false
                )
                logActivity(
                    AgentRole.PACKAGE_MANAGER,
                    "INSTALL",
                    if (pkgResult.installedPackages.isEmpty()) "Dependencies verified."
                    else "Installed ${pkgResult.installedPackages.joinToString(", ")}"
                )

                // 4. BUILD -> TEST -> DIAGNOSE -> FIX -> REBUILD LOOP
                var attempt = 0
                var verifiedSuccess = false
                var latestBlocker: String? = null

                while (attempt <= maxRetries) {
                    _state.update {
                        it.copy(
                            currentPhase = if (attempt == 0) "BUILD" else "REBUILD ($attempt/$maxRetries)",
                            activeAgent = AgentRole.BUILDER,
                            retryAttempt = attempt
                        )
                    }
                    val loopBuildVerb = if (stack == TechStack.ANDROID_COMPOSE) "Validating" else "Building"
                    projectRepository.updateBuildStatus(projectId, BuildStatus.BUILDING, "$loopBuildVerb workspace...")
                    val currentFiles = projectRepository.getFiles(projectId)
                    val build = ProjectBuildEngine.buildProject(project.name, stack, currentFiles)
                    _state.update {
                        it.copy(
                            buildLogs = build.logs,
                            diagnostics = build.diagnostics,
                            compiledPreviewHtml = build.compiledPreviewHtml
                        )
                    }

                    val collectedErrors = mutableListOf<String>()
                    build.diagnostics.filter { it.severity == IssueSeverity.ERROR }.forEach {
                        collectedErrors += "${it.filePath ?: "project"}:${it.line ?: 1} ${it.message}"
                    }

                    if (build.success && build.compiledPreviewHtml != null) {
                        _state.update { it.copy(currentPhase = "TEST", activeAgent = AgentRole.QA) }
                        logActivity(AgentRole.QA, "TEST", "Verifying rendered DOM, responsiveness, and runtime execution...")
                        val qa = previewVerifier.verify(build.compiledPreviewHtml)
                        _state.update {
                            it.copy(
                                buildLogs = build.logs + listOf("[qa] ${qa.domSummary}") + qa.runtimeErrors.map { e -> "[qa-error] $e" }
                            )
                        }
                        if (qa.passed) {
                            verifiedSuccess = true
                            logActivity(AgentRole.QA, "VERIFIED", "All checks passed.", qa.domSummary)
                            break
                        } else {
                            collectedErrors.addAll(qa.runtimeErrors)
                            logActivity(
                                AgentRole.QA,
                                "FAILED",
                                "QA detected ${qa.runtimeErrors.size} runtime error(s).",
                                qa.runtimeErrors.joinToString("\n"),
                                isError = true
                            )
                        }
                    } else if (build.success) {
                        verifiedSuccess = true
                        logActivity(
                            AgentRole.BUILDER,
                            "VERIFIED",
                            if (stack == TechStack.ANDROID_COMPOSE)
                                "Static build validation passed. This checks syntax only — export the project and compile with Gradle (locally or via CI, e.g. GitHub Actions) to get a real APK."
                            else
                                "Static build validation passed."
                        )
                        break
                    } else {
                        logActivity(
                            AgentRole.BUILDER,
                            "FAILED",
                            "Build failed with ${collectedErrors.size} error(s).",
                            collectedErrors.joinToString("\n"),
                            isError = true
                        )
                    }

                    if (attempt >= maxRetries) {
                        latestBlocker = "Stopped after $maxRetries repair attempts. Remaining errors:\n${collectedErrors.joinToString("\n")}"
                        break
                    }

                    // 5. DEBUGGER AGENT
                    attempt++
                    _state.update {
                        it.copy(
                            currentPhase = "DIAGNOSE & FIX ($attempt/$maxRetries)",
                            activeAgent = AgentRole.DEBUGGER,
                            retryAttempt = attempt
                        )
                    }
                    logActivity(
                        AgentRole.DEBUGGER,
                        "DIAGNOSE",
                        "Diagnosing build/runtime errors (attempt $attempt/$maxRetries)..."
                    )

                    val debugResponse = invokeLlmForText(
                        adapter = adapter,
                        systemPrompt = """
                            You are the Debugger Agent. Read the exact errors and fix only the broken code while preserving working code.
                            Respond with a brief explanation followed by updated files using:
                            ===FILE: relative/path.ext===
                            <fixed complete file content>
                            ===END_FILE===
                        """.trimIndent(),
                        userPrompt = """
                            Errors:
                            ${collectedErrors.joinToString("\n")}

                            Current project files:
                            ${currentFiles.joinToString("\n\n") { "===FILE: ${it.path}===\n${it.content}\n===END_FILE===" }}
                        """.trimIndent()
                    )

                    val patchedFiles = parseFileBlocks(debugResponse)
                    if (patchedFiles.isEmpty()) {
                        latestBlocker = "Debugger Agent could not produce a valid file patch for:\n${collectedErrors.joinToString("\n")}"
                        logActivity(AgentRole.DEBUGGER, "BLOCKED", latestBlocker, isError = true)
                        break
                    }
                    projectRepository.applyBatchFiles(
                        projectId = projectId,
                        filesToWrite = patchedFiles,
                        undoLabel = "Debugger fix #$attempt",
                        autoSnapshotBefore = false
                    ).getOrThrow()
                    logActivity(
                        AgentRole.DEBUGGER,
                        "FIX",
                        "Applied targeted fix to ${patchedFiles.keys.joinToString(", ")}; requesting rebuild..."
                    )
                }

                // Finalize tasks & snapshot
                val latestTasks = projectRepository.observeTasks(projectId).first()
                if (verifiedSuccess) {
                    latestTasks.forEach { projectRepository.updateTaskStatus(projectId, it.id, TaskStatus.DONE.name) }
                    projectRepository.updateBuildStatus(projectId, BuildStatus.SUCCESS, "Autonomous build & verification succeeded")
                    projectRepository.createSnapshot(
                        projectId = projectId,
                        name = "Verified Build",
                        message = "Passed build & QA for: ${userPrompt.take(50)}",
                        isAuto = true,
                        isVerifiedWorking = true
                    )
                    logActivity(AgentRole.ORCHESTRATOR, "SUCCESS", "Project built, verified, and snapshotted cleanly.")
                } else {
                    projectRepository.updateBuildStatus(projectId, BuildStatus.FAILED, latestBlocker ?: "Unresolved build errors")
                    logActivity(
                        AgentRole.ORCHESTRATOR,
                        "BLOCKER",
                        "Autonomous loop halted with unresolved errors.",
                        latestBlocker,
                        isError = true
                    )
                }

                _state.update {
                    it.copy(
                        isRunning = false,
                        currentPhase = if (verifiedSuccess) "COMPLETE" else "BLOCKED",
                        activeAgent = AgentRole.ORCHESTRATOR,
                        streamingTokenPreview = "",
                        blockerMessage = latestBlocker
                    )
                }
            } catch (e: CancellationException) {
                logActivity(AgentRole.ORCHESTRATOR, "INTERRUPTED", "Execution paused/interrupted by user.")
                _state.update {
                    it.copy(
                        isRunning = false,
                        isPaused = true,
                        currentPhase = "PAUSED",
                        streamingTokenPreview = ""
                    )
                }
            } catch (t: Throwable) {
                val msg = t.message ?: "Autonomous agent error"
                logActivity(AgentRole.ORCHESTRATOR, "ERROR", msg, isError = true)
                projectRepository.updateBuildStatus(projectId, BuildStatus.FAILED, msg)
                _state.update {
                    it.copy(
                        isRunning = false,
                        currentPhase = "FAILED",
                        streamingTokenPreview = "",
                        blockerMessage = msg
                    )
                }
            }
        }
    }

    fun interruptExecution() {
        scope.launch {
            modelManager.getCurrentAdapter()?.cancelGeneration()
            activeJob?.cancel()
        }
    }

    fun resumeWithInstruction(projectId: String, extraInstruction: String) {
        val combined = buildString {
            pausedContextPrompt?.let { append("Original goal: ").append(it).append("\n") }
            append("Additional user instruction: ").append(extraInstruction)
        }
        startAutonomousDevelopment(projectId, combined)
    }

    private suspend fun invokeLlmForText(
        adapter: LocalModelAdapter,
        systemPrompt: String,
        userPrompt: String
    ): String {
        val buffer = StringBuilder()
        _state.update { it.copy(streamingTokenPreview = "") }
        adapter.generateStream(systemPrompt, userPrompt).collect { chunk ->
            buffer.append(chunk)
            val tail = if (buffer.length > 600) buffer.substring(buffer.length - 600) else buffer.toString()
            _state.update { it.copy(streamingTokenPreview = tail) }
        }
        return buffer.toString()
    }

    private fun logActivity(
        role: AgentRole,
        phase: String,
        message: String,
        detail: String? = null,
        isError: Boolean = false
    ) {
        val item = AgentActivityLog(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            role = role,
            phase = phase,
            message = message,
            detail = detail,
            isError = isError
        )
        _state.update { it.copy(activityLogs = (it.activityLogs + item).takeLast(100)) }
    }

    private data class ParsedTask(val title: String, val description: String, val agent: String)
    private data class ParsedPlan(
        val understanding: String,
        val techStack: TechStack,
        val planSummary: String,
        val tasks: List<ParsedTask>
    )

    private fun parsePlanJson(raw: String, fallbackPrompt: String): ParsedPlan {
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart in 0 until jsonEnd) {
            val sub = raw.substring(jsonStart, jsonEnd + 1)
            val obj = runCatching { JSONObject(sub) }.getOrNull()
            if (obj != null) {
                val stack = runCatching {
                    TechStack.valueOf(obj.optString("techStack", TechStack.HTML_JS.name))
                }.getOrDefault(TechStack.HTML_JS)
                val tasksArr = obj.optJSONArray("tasks") ?: JSONArray()
                val parsedTasks = mutableListOf<ParsedTask>()
                for (i in 0 until tasksArr.length()) {
                    val t = tasksArr.optJSONObject(i) ?: continue
                    parsedTasks += ParsedTask(
                        title = t.optString("title", "Implementation step ${i + 1}"),
                        description = t.optString("description", ""),
                        agent = t.optString("agent", AgentRole.DEVELOPER.name)
                    )
                }
                return ParsedPlan(
                    understanding = obj.optString("understanding", "Build application for: $fallbackPrompt"),
                    techStack = stack,
                    planSummary = obj.optString("planSummary", "Modular architecture with isolated build verification."),
                    tasks = parsedTasks.ifEmpty { defaultTasks() }
                )
            }
        }
        return ParsedPlan(
            understanding = "Build application matching: $fallbackPrompt",
            techStack = TechStack.HTML_JS,
            planSummary = raw.take(300).ifBlank { "Plan -> Code -> Install -> Build -> Verify" },
            tasks = defaultTasks()
        )
    }

    private fun defaultTasks() = listOf(
        ParsedTask("Design application structure", "Plan entry point, UI layout, and state flow", AgentRole.PLANNER.name),
        ParsedTask("Implement source files", "Generate clean HTML, CSS, and modular JS/UI files", AgentRole.DEVELOPER.name),
        ParsedTask("Resolve dependencies", "Update package.json and lockfile", AgentRole.PACKAGE_MANAGER.name),
        ParsedTask("Build & verify runtime", "Compile bundle and test DOM interactions", AgentRole.QA.name)
    )

    private fun parseFileBlocks(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val blockRegex = Regex("""===FILE:\s*([^\r\n=]+?)\s*===\r?\n([\s\S]*?)===END_FILE===""")
        blockRegex.findAll(raw).forEach { match ->
            val path = match.groupValues[1].trim()
            val content = match.groupValues[2].trimEnd()
            if (path.isNotBlank() && content.isNotBlank()) {
                result[path] = content
            }
        }
        if (result.isNotEmpty()) return result

        // Secondary fallback: Markdown fenced blocks with filename comment/header like ```html index.html
        val fenceRegex = Regex("""```(?:[a-zA-Z0-9_-]+)?\s+([a-zA-Z0-9_./-]+\.[a-zA-Z0-9]+)\r?\n([\s\S]*?)```""")
        fenceRegex.findAll(raw).forEach { match ->
            val path = match.groupValues[1].trim()
            val content = match.groupValues[2].trimEnd()
            if (path.isNotBlank() && content.isNotBlank()) {
                result[path] = content
            }
        }
        return result
    }
}
