package com.example.data.model

enum class TechStack(val label: String, val badge: String) {
    HTML_JS("HTML / CSS / JS", "WEB"),
    REACT_VITE("React + Vite", "REACT"),
    ANDROID_COMPOSE("Kotlin + Compose", "KOTLIN")
}

enum class BuildStatus(val label: String) {
    IDLE("Idle"),
    BUILDING("Building"),
    SUCCESS("Build Passed"),
    FAILED("Build Failed")
}

enum class TaskStatus {
    PENDING,
    IN_PROGRESS,
    DONE,
    FAILED
}

enum class AgentRole(val displayName: String, val shortCode: String) {
    ORCHESTRATOR("Orchestrator", "ORCH"),
    PLANNER("Planner Agent", "PLAN"),
    DEVELOPER("Developer Agent", "DEV"),
    PACKAGE_MANAGER("Package Manager", "PKG"),
    BUILDER("Build Agent", "BUILD"),
    DEBUGGER("Debugger Agent", "DEBUG"),
    QA("QA Agent", "QA")
}

enum class ModelDownloadStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY,
    INCOMPATIBLE,
    ERROR
}

enum class LlmBackendType(val label: String) {
    CPU("On-Device CPU"),
    GPU("On-Device GPU (OpenCL)"),
    LOCAL_SERVER("Local LAN Server")
}

enum class DiffLineType {
    CONTEXT,
    ADDED,
    REMOVED
}

data class DiffLine(
    val type: DiffLineType,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val content: String
)

enum class FileChangeType {
    ADDED,
    MODIFIED,
    DELETED,
    UNCHANGED
}

data class FileDiff(
    val path: String,
    val changeType: FileChangeType,
    val addedLines: Int,
    val removedLines: Int,
    val lines: List<DiffLine>
)

data class DiagnosticIssue(
    val id: String,
    val severity: IssueSeverity,
    val filePath: String?,
    val line: Int?,
    val message: String,
    val source: String,
    val resolved: Boolean = false
)

enum class IssueSeverity {
    ERROR,
    WARNING,
    INFO
}

data class AgentActivityLog(
    val id: String,
    val timestamp: Long,
    val role: AgentRole,
    val phase: String,
    val message: String,
    val detail: String? = null,
    val isError: Boolean = false
)

data class TerminalEntry(
    val id: String,
    val timestamp: Long,
    val stream: TerminalStream,
    val text: String
)

enum class TerminalStream {
    COMMAND,
    STDOUT,
    STDERR,
    SYSTEM
}

data class SnapshotFileItem(
    val path: String,
    val content: String,
    val language: String
)

data class UndoRedoState(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String? = null,
    val redoLabel: String? = null
)
