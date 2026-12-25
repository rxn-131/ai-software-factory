package com.example.engine

import com.example.data.local.ProjectFileEntity
import com.example.data.model.BuildStatus
import com.example.data.model.TechStack
import com.example.data.model.TerminalEntry
import com.example.data.model.TerminalStream
import com.example.data.repository.ProjectRepository
import com.example.data.version.DiffEngine
import java.util.UUID

class TerminalEngine(
    private val projectRepository: ProjectRepository,
    private val previewVerifier: IsolatedPreviewVerifier
) {
    private val blockedPatterns = listOf(
        "rm -rf /", "sudo", "su ", "chmod ", "chown ", "curl ", "wget ",
        "sh -c", "bash ", "/etc/", "/data/", "/system/", ".."
    )

    suspend fun executeCommand(
        projectId: String,
        rawCommand: String,
        onBuildPreviewReady: (String?) -> Unit
    ): List<TerminalEntry> {
        val cmd = rawCommand.trim()
        val entries = mutableListOf<TerminalEntry>()
        if (cmd.isEmpty()) return entries

        entries += entry(TerminalStream.COMMAND, "$ $cmd")

        val lower = cmd.lowercase()
        if (blockedPatterns.any { lower.contains(it) }) {
            entries += entry(
                TerminalStream.STDERR,
                "Security Policy: Command blocked. Arbitrary host OS shell execution and path traversal are prohibited."
            )
            return entries
        }

        val project = projectRepository.getProject(projectId) ?: run {
            entries += entry(TerminalStream.STDERR, "Workspace error: Active project not found.")
            return entries
        }
        val files = projectRepository.getFiles(projectId)
        val parts = cmd.split(Regex("\\s+"))
        val head = parts.firstOrNull().orEmpty()

        when (head) {
            "help" -> {
                entries += entry(
                    TerminalStream.STDOUT,
                    """
                    Permitted Sandbox Commands:
                      ls                       List virtual project files
                      cat <file>               Print file contents
                      touch <file>             Create empty file
                      rm <file>                Delete file from workspace
                      npm install [pkg...]     Resolve packages & update package-lock.json
                      npm run build | dev      Run isolated build & live preview check
                      npm test                 Run WebView runtime & DOM verification
                      git status | log | diff  Inspect version snapshots & changes
                      pwd | clear | help       Workspace helpers
                    """.trimIndent()
                )
            }
            "pwd" -> {
                entries += entry(TerminalStream.STDOUT, "/workspace/${project.name.lowercase().replace(' ', '-')}")
            }
            "ls" -> {
                if (files.isEmpty()) {
                    entries += entry(TerminalStream.STDOUT, "(empty workspace)")
                } else {
                    entries += entry(TerminalStream.STDOUT, files.joinToString("\n") { "${it.path}  (${it.content.length} B)" })
                }
            }
            "cat" -> {
                val target = parts.getOrNull(1)
                if (target == null) {
                    entries += entry(TerminalStream.STDERR, "Usage: cat <relative-path>")
                } else {
                    val file = files.firstOrNull { it.path == target }
                    if (file == null) entries += entry(TerminalStream.STDERR, "cat: $target: No such file")
                    else entries += entry(TerminalStream.STDOUT, file.content)
                }
            }
            "touch" -> {
                val target = parts.getOrNull(1)
                if (target == null) {
                    entries += entry(TerminalStream.STDERR, "Usage: touch <relative-path>")
                } else {
                    projectRepository.writeFile(projectId, target, "").fold(
                        onSuccess = { entries += entry(TerminalStream.STDOUT, "Created $target") },
                        onFailure = { entries += entry(TerminalStream.STDERR, it.message ?: "Failed") }
                    )
                }
            }
            "rm" -> {
                val target = parts.getOrNull(1)
                if (target == null) {
                    entries += entry(TerminalStream.STDERR, "Usage: rm <relative-path>")
                } else {
                    projectRepository.deleteFile(projectId, target).fold(
                        onSuccess = { entries += entry(TerminalStream.STDOUT, "Removed $target") },
                        onFailure = { entries += entry(TerminalStream.STDERR, it.message ?: "Failed") }
                    )
                }
            }
            "npm" -> {
                handleNpm(projectId, project.name, project.techStack, files, parts.drop(1), entries, onBuildPreviewReady)
            }
            "git" -> {
                handleGit(projectId, files, parts.drop(1), entries)
            }
            else -> {
                entries += entry(
                    TerminalStream.STDERR,
                    "Unknown or restricted command '$head'. Run 'help' to see permitted sandbox commands."
                )
            }
        }
        return entries
    }

    private suspend fun handleNpm(
        projectId: String,
        projectName: String,
        techStackName: String,
        files: List<ProjectFileEntity>,
        args: List<String>,
        entries: MutableList<TerminalEntry>,
        onBuildPreviewReady: (String?) -> Unit
    ) {
        val sub = args.firstOrNull().orEmpty()
        when (sub) {
            "install", "i" -> {
                val pkgs = args.drop(1).filterNot { it.startsWith("-") }
                val res = PackageRegistryEngine.inspectAndInstall(files, pkgs)
                projectRepository.applyBatchFiles(
                    projectId = projectId,
                    filesToWrite = mapOf(
                        "package.json" to res.updatedPackageJson,
                        "package-lock.json" to res.generatedLockfileJson
                    ),
                    undoLabel = "npm install ${pkgs.joinToString(" ")}",
                    autoSnapshotBefore = false
                )
                res.logs.forEach { entries += entry(TerminalStream.STDOUT, it) }
            }
            "run" -> {
                val script = args.getOrNull(1).orEmpty()
                if (script == "build" || script == "dev") {
                    val stack = runCatching { TechStack.valueOf(techStackName) }.getOrDefault(TechStack.HTML_JS)
                    val build = ProjectBuildEngine.buildProject(projectName, stack, files)
                    build.logs.forEach { line ->
                        val stream = if (line.startsWith("[error]")) TerminalStream.STDERR else TerminalStream.STDOUT
                        entries += entry(stream, line)
                    }
                    if (build.success) {
                        onBuildPreviewReady(build.compiledPreviewHtml)
                        val msg = if (stack == TechStack.ANDROID_COMPOSE)
                            "Static validation passed via terminal (not a compiled APK)"
                        else
                            "Build succeeded via terminal"
                        projectRepository.updateBuildStatus(projectId, BuildStatus.SUCCESS, msg)
                    } else {
                        projectRepository.updateBuildStatus(projectId, BuildStatus.FAILED, "Build failed (${build.diagnostics.size} diagnostics)")
                    }
                } else {
                    entries += entry(TerminalStream.STDERR, "Script '$script' not defined. Try 'npm run build' or 'npm run dev'.")
                }
            }
            "test" -> {
                val stack = runCatching { TechStack.valueOf(techStackName) }.getOrDefault(TechStack.HTML_JS)
                val build = ProjectBuildEngine.buildProject(projectName, stack, files)
                if (!build.success || build.compiledPreviewHtml == null) {
                    build.logs.forEach { entries += entry(TerminalStream.STDERR, it) }
                    return
                }
                val qa = previewVerifier.verify(build.compiledPreviewHtml)
                entries += entry(TerminalStream.STDOUT, "[qa] ${qa.domSummary}")
                qa.runtimeErrors.forEach { entries += entry(TerminalStream.STDERR, "[runtime-error] $it") }
                entries += entry(
                    if (qa.passed) TerminalStream.STDOUT else TerminalStream.STDERR,
                    if (qa.passed) "[test] PASS: Zero runtime errors." else "[test] FAIL: Runtime errors detected."
                )
            }
            else -> {
                entries += entry(TerminalStream.STDERR, "Unsupported npm subcommand '$sub'. Use install, run build, run dev, or test.")
            }
        }
    }

    private suspend fun handleGit(
        projectId: String,
        files: List<ProjectFileEntity>,
        args: List<String>,
        entries: MutableList<TerminalEntry>
    ) {
        val sub = args.firstOrNull() ?: "status"
        val snapshots = projectRepository.observeSnapshots(projectId)
        when (sub) {
            "status" -> {
                entries += entry(TerminalStream.STDOUT, "Tracked workspace files: ${files.size}")
            }
            "log" -> {
                entries += entry(TerminalStream.STDOUT, "See Version History panel for full snapshot timeline and instant rollback.")
            }
            "diff" -> {
                entries += entry(TerminalStream.STDOUT, "Open Version History -> Compare to inspect line-by-line file diffs.")
            }
            else -> {
                entries += entry(TerminalStream.STDERR, "Supported git aliases: status, log, diff.")
            }
        }
    }

    private fun entry(stream: TerminalStream, text: String) = TerminalEntry(
        id = UUID.randomUUID().toString(),
        timestamp = System.currentTimeMillis(),
        stream = stream,
        text = text
    )
}
