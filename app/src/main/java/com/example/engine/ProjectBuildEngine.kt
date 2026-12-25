package com.example.engine

import com.example.data.local.ProjectFileEntity
import com.example.data.model.DiagnosticIssue
import com.example.data.model.IssueSeverity
import com.example.data.model.TechStack
import org.json.JSONObject
import java.util.UUID

data class BuildOutcome(
    val success: Boolean,
    val logs: List<String>,
    val diagnostics: List<DiagnosticIssue>,
    val compiledPreviewHtml: String?
)

/**
 * Isolated static analyzer, module bundler, and preview compiler.
 * Validates JSON, HTML, CSS, JS/TS/JSX, and Kotlin syntax and produces
 * an executable preview bundle for web targets without touching host OS.
 */
object ProjectBuildEngine {

    private val relativeImportRegex = Regex("""(?:import|export)\s+(?:[\s\S]*?\s+from\s+)?['"](\.[^'"]+)['"]""")
    private val scriptSrcRegex = Regex("""<script[^>]+src\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
    private val linkHrefRegex = Regex("""<link[^>]+href\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)

    fun buildProject(
        projectName: String,
        techStack: TechStack,
        files: List<ProjectFileEntity>
    ): BuildOutcome {
        val logs = mutableListOf<String>()
        val diagnostics = mutableListOf<DiagnosticIssue>()
        logs += "[build] Starting isolated build for '$projectName' (${techStack.label})..."
        logs += "[build] Scanning ${files.size} project files in virtual workspace."

        if (files.isEmpty()) {
            diagnostics += issue(IssueSeverity.ERROR, null, null, "Workspace contains no source files.", "build")
            logs += "[error] Workspace is empty."
            return BuildOutcome(false, logs, diagnostics, null)
        }

        val fileMap = files.associateBy { it.path }

        // 1. Validate all JSON files
        files.filter { it.path.endsWith(".json") || it.path.endsWith(".webmanifest") }.forEach { jsonFile ->
            runCatching { JSONObject(jsonFile.content) }.onFailure { err ->
                diagnostics += issue(
                    IssueSeverity.ERROR,
                    jsonFile.path,
                    extractLineFromJsonError(err.message),
                    "Invalid JSON in ${jsonFile.path}: ${err.message}",
                    "json-validator"
                )
                logs += "[error] ${jsonFile.path}: ${err.message}"
            }
        }

        if (techStack == TechStack.ANDROID_COMPOSE) {
            logs += "[build] NOTE: this checks syntax/structure only. It does NOT invoke the Kotlin or Android Gradle compiler, and produces no APK."
            validateKotlinProject(files, logs, diagnostics)
            val ok = diagnostics.none { it.severity == IssueSeverity.ERROR }
            logs += if (ok) {
                "[build] Static validation passed — no syntax issues found. This is NOT a compiled APK. Export the project (ZIP) and run './gradlew assembleDebug', or build it via GitHub Actions / another CI service, to get a real APK."
            } else {
                "[build] Static validation failed with ${diagnostics.count { it.severity == IssueSeverity.ERROR }} error(s). Fixing these does not guarantee a real Gradle build will succeed — only an actual compile can confirm that."
            }
            return BuildOutcome(ok, logs, diagnostics, null)
        }

        // 2. Web build: require index.html
        val indexHtml = fileMap["index.html"]
        if (indexHtml == null) {
            diagnostics += issue(IssueSeverity.ERROR, "index.html", 1, "Missing entry point index.html", "bundler")
            logs += "[error] Missing entry point index.html."
            return BuildOutcome(false, logs, diagnostics, null)
        }

        // 3. Validate HTML structure and referenced local assets
        validateHtml(indexHtml, fileMap, logs, diagnostics)

        // 4. Validate CSS files
        files.filter { it.path.endsWith(".css") }.forEach { cssFile ->
            validateBracesAndStrings(cssFile.path, cssFile.content, isCss = true)?.let {
                diagnostics += it
                logs += "[error] ${it.filePath}:${it.line ?: 1} ${it.message}"
            }
        }

        // 5. Validate JS/JSX/TS/TSX syntax and relative imports
        val codeFiles = files.filter {
            it.path.endsWith(".js") || it.path.endsWith(".mjs") ||
                it.path.endsWith(".jsx") || it.path.endsWith(".ts") || it.path.endsWith(".tsx")
        }
        codeFiles.forEach { codeFile ->
            validateBracesAndStrings(codeFile.path, codeFile.content, isCss = false)?.let {
                diagnostics += it
                logs += "[error] ${it.filePath}:${it.line ?: 1} ${it.message}"
            }
            relativeImportRegex.findAll(codeFile.content).forEach { match ->
                val relTarget = resolveRelativePath(codeFile.path, match.groupValues[1])
                if (!existsWithOptionalExtensions(relTarget, fileMap)) {
                    val msg = "Unresolved relative import '${match.groupValues[1]}' (expected '$relTarget')"
                    diagnostics += issue(IssueSeverity.ERROR, codeFile.path, null, msg, "module-resolver")
                    logs += "[error] ${codeFile.path}: $msg"
                }
            }
        }

        // 6. Check external dependencies declared in package.json
        val externalImports = PackageRegistryEngine.detectExternalImports(files)
        val pkgJson = fileMap["package.json"]?.let { runCatching { JSONObject(it.content) }.getOrNull() }
        val declaredDeps = mutableSetOf<String>().apply {
            pkgJson?.optJSONObject("dependencies")?.keys()?.forEach { add(it) }
            pkgJson?.optJSONObject("devDependencies")?.keys()?.forEach { add(it) }
        }
        externalImports.forEach { pkg ->
            if (pkg !in declaredDeps) {
                val msg = "Imported package '$pkg' is missing from package.json dependencies."
                diagnostics += issue(IssueSeverity.ERROR, "package.json", null, msg, "pkg-audit")
                logs += "[error] package.json: $msg"
            }
        }

        val hasErrors = diagnostics.any { it.severity == IssueSeverity.ERROR }
        if (hasErrors) {
            logs += "[build] Build failed with ${diagnostics.count { it.severity == IssueSeverity.ERROR }} error(s)."
            return BuildOutcome(false, logs, diagnostics, null)
        }

        // 7. Assemble self-contained executable preview HTML
        val previewHtml = assemblePreviewHtml(indexHtml.content, files, fileMap)
        logs += "[build] Bundled ${files.size} virtual assets into preview target."
        logs += "[build] Static analysis & bundle compilation succeeded."
        return BuildOutcome(true, logs, diagnostics, previewHtml)
    }

    private fun validateHtml(
        indexHtml: ProjectFileEntity,
        fileMap: Map<String, ProjectFileEntity>,
        logs: MutableList<String>,
        diagnostics: MutableList<DiagnosticIssue>
    ) {
        val html = indexHtml.content
        if (!html.contains("<html", ignoreCase = true) && !html.contains("<body", ignoreCase = true)) {
            diagnostics += issue(IssueSeverity.WARNING, indexHtml.path, 1, "index.html lacks standard <html>/<body> structure.", "html-lint")
        }
        scriptSrcRegex.findAll(html).forEach { match ->
            val src = match.groupValues[1]
            if (!src.startsWith("http://") && !src.startsWith("https://") && !src.startsWith("data:")) {
                val clean = src.removePrefix("./").removePrefix("/")
                if (!existsWithOptionalExtensions(clean, fileMap)) {
                    val msg = "Script src '$src' does not exist in project files."
                    diagnostics += issue(IssueSeverity.ERROR, indexHtml.path, null, msg, "html-bundler")
                    logs += "[error] index.html: $msg"
                }
            }
        }
        linkHrefRegex.findAll(html).forEach { match ->
            val href = match.groupValues[1]
            if (!href.startsWith("http://") && !href.startsWith("https://") && !href.startsWith("data:") && href.endsWith(".css")) {
                val clean = href.removePrefix("./").removePrefix("/")
                if (!fileMap.containsKey(clean)) {
                    val msg = "Stylesheet href '$href' does not exist in project files."
                    diagnostics += issue(IssueSeverity.ERROR, indexHtml.path, null, msg, "html-bundler")
                    logs += "[error] index.html: $msg"
                }
            }
        }
    }

    private fun validateKotlinProject(
        files: List<ProjectFileEntity>,
        logs: MutableList<String>,
        diagnostics: MutableList<DiagnosticIssue>
    ) {
        val ktFiles = files.filter { it.path.endsWith(".kt") || it.path.endsWith(".kts") }
        if (ktFiles.isEmpty()) {
            diagnostics += issue(IssueSeverity.ERROR, null, null, "No Kotlin source files found.", "kotlin-check")
            return
        }
        ktFiles.forEach { file ->
            validateBracesAndStrings(file.path, file.content, isCss = false)?.let {
                diagnostics += it
                logs += "[error] ${it.filePath}:${it.line ?: 1} ${it.message}"
            }
        }
    }

    /**
     * Checks balanced braces/parens/brackets and unclosed string literals or block comments.
     */
    private fun validateBracesAndStrings(
        path: String,
        content: String,
        isCss: Boolean
    ): DiagnosticIssue? {
        val stack = ArrayDeque<Pair<Char, Int>>()
        var line = 1
        var i = 0
        var inSingle = false
        var inDouble = false
        var inTemplate = false
        var inLineComment = false
        var inBlockComment = false

        while (i < content.length) {
            val c = content[i]
            val next = content.getOrNull(i + 1)

            if (c == '\n') {
                line++
                inLineComment = false
                if (inSingle || inDouble) {
                    return issue(
                        IssueSeverity.ERROR,
                        path,
                        line - 1,
                        "Unterminated string literal at line ${line - 1}",
                        "syntax-lexer"
                    )
                }
                i++
                continue
            }

            if (inLineComment) {
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }

            if (!inSingle && !inDouble && !inTemplate) {
                if (!isCss && c == '/' && next == '/') {
                    inLineComment = true
                    i += 2
                    continue
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true
                    i += 2
                    continue
                }
                if (c == '\'' && !isCss) {
                    // Basic heuristic: ignore apostrophes inside JSX text by checking if it's JS/TS/Kotlin
                    // Actually for JSX files we skip strict single-quote balance outside <script> expressions
                    if (!path.endsWith(".jsx") && !path.endsWith(".tsx")) {
                        inSingle = true
                    }
                    i++
                    continue
                }
                if (c == '"') {
                    if (!path.endsWith(".jsx") && !path.endsWith(".tsx")) {
                        inDouble = true
                    }
                    i++
                    continue
                }
                if (c == '`' && !isCss) {
                    inTemplate = true
                    i++
                    continue
                }
                when (c) {
                    '{', '(', '[' -> stack.addLast(c to line)
                    '}', ')', ']' -> {
                        if (stack.isEmpty()) {
                            return issue(
                                IssueSeverity.ERROR,
                                path,
                                line,
                                "Unexpected closing '$c' at line $line",
                                "syntax-lexer"
                            )
                        }
                        val (open, openLine) = stack.removeLast()
                        val matches = (open == '{' && c == '}') ||
                            (open == '(' && c == ')') ||
                            (open == '[' && c == ']')
                        if (!matches) {
                            return issue(
                                IssueSeverity.ERROR,
                                path,
                                line,
                                "Mismatched '$c' at line $line (expected closing for '$open' from line $openLine)",
                                "syntax-lexer"
                            )
                        }
                    }
                }
            } else {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (inSingle && c == '\'') inSingle = false
                else if (inDouble && c == '"') inDouble = false
                else if (inTemplate && c == '`') inTemplate = false
            }
            i++
        }

        if (inBlockComment) {
            return issue(IssueSeverity.ERROR, path, line, "Unclosed block comment /* ... */", "syntax-lexer")
        }
        if (inTemplate) {
            return issue(IssueSeverity.ERROR, path, line, "Unclosed template literal `...`", "syntax-lexer")
        }
        if (stack.isNotEmpty()) {
            val (open, openLine) = stack.last()
            return issue(
                IssueSeverity.ERROR,
                path,
                openLine,
                "Unclosed '$open' opened at line $openLine",
                "syntax-lexer"
            )
        }
        return null
    }

    private fun assemblePreviewHtml(
        rawIndexHtml: String,
        files: List<ProjectFileEntity>,
        fileMap: Map<String, ProjectFileEntity>
    ): String {
        var html = rawIndexHtml

        // Inject telemetry bridge right at the top of <head> to catch early V8 errors
        val telemetryBridge = """
            <script>
            (function() {
              const forward = (level, msg) => {
                try {
                  if (window.__FORGE_TELEMETRY__) {
                    window.__FORGE_TELEMETRY__.onLog(level, String(msg));
                  }
                } catch (_) {}
              };
              const origErr = console.error;
              console.error = function() {
                forward('ERROR', Array.from(arguments).map(a => typeof a === 'object' ? JSON.stringify(a) : String(a)).join(' '));
                origErr.apply(console, arguments);
              };
              const origWarn = console.warn;
              console.warn = function() {
                forward('WARN', Array.from(arguments).map(a => String(a)).join(' '));
                origWarn.apply(console, arguments);
              };
              const origLog = console.log;
              console.log = function() {
                forward('LOG', Array.from(arguments).map(a => String(a)).join(' '));
                origLog.apply(console, arguments);
              };
              window.addEventListener('error', function(e) {
                forward('ERROR', (e.message || 'Uncaught Error') + (e.filename ? ' (' + e.filename + ':' + e.lineno + ')' : ''));
              });
              window.addEventListener('unhandledrejection', function(e) {
                forward('ERROR', 'Unhandled Promise Rejection: ' + (e.reason && e.reason.message ? e.reason.message : e.reason));
              });
            })();
            </script>
        """.trimIndent()

        val importMapJson = PackageRegistryEngine.buildImportMapJson(files)
        val importMapTag = if (importMapJson != null) {
            "<script type=\"importmap\">\n$importMapJson\n</script>"
        } else {
            ""
        }

        // Inline local <link rel="stylesheet" href="...">
        html = Regex("""<link[^>]+href\s*=\s*['"]([^'"]+\.css)['"][^>]*>""", RegexOption.IGNORE_CASE)
            .replace(html) { match ->
                val href = match.groupValues[1].removePrefix("./").removePrefix("/")
                val cssContent = fileMap[href]?.content
                if (cssContent != null) "<style data-vfs=\"$href\">\n$cssContent\n</style>" else match.value
            }

        // Also inline any src/*.css not linked in index.html if React/Vite style
        val extraCss = files.filter {
            it.path.endsWith(".css") && !html.contains("data-vfs=\"${it.path}\"")
        }.joinToString("\n") { "<style data-vfs=\"${it.path}\">\n${it.content}\n</style>" }

        // Resolve local <script ... src="..."> into inline scripts or bundled ES module runner
        val vfsJsFiles = files.filter {
            it.path.endsWith(".js") || it.path.endsWith(".mjs") ||
                it.path.endsWith(".jsx") || it.path.endsWith(".ts") || it.path.endsWith(".tsx")
        }

        // Inline standard local scripts
        html = Regex("""<script([^>]*)src\s*=\s*['"]([^'"]+)['"]([^>]*)>\s*</script>""", RegexOption.IGNORE_CASE)
            .replace(html) { match ->
                val attrs = (match.groupValues[1] + " " + match.groupValues[3]).trim()
                val src = match.groupValues[2]
                if (src.startsWith("http://") || src.startsWith("https://")) {
                    match.value
                } else {
                    val clean = src.removePrefix("./").removePrefix("/")
                    val target = fileMap[clean]
                    if (target != null) {
                        val bundledCode = bundleRelativeModules(clean, vfsJsFiles.associateBy { it.path })
                        if (attrs.contains("module", ignoreCase = true)) {
                            "<script type=\"module\">\n$bundledCode\n</script>"
                        } else {
                            "<script>\n$bundledCode\n</script>"
                        }
                    } else {
                        match.value
                    }
                }
            }

        val headInjection = "$telemetryBridge\n$importMapTag\n$extraCss"
        html = if (html.contains("<head>", ignoreCase = true)) {
            html.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>\n$headInjection")
        } else {
            "$headInjection\n$html"
        }
        return html
    }

    /**
     * Inlines local relative JS imports recursively in topological order so multi-file
     * HTML/JS projects run 100% offline inside a single isolated WebView document.
     */
    private fun bundleRelativeModules(
        entryPath: String,
        codeMap: Map<String, ProjectFileEntity>,
        visited: MutableSet<String> = mutableSetOf()
    ): String {
        if (!visited.add(entryPath)) return ""
        val file = codeMap[entryPath] ?: return ""
        val sb = StringBuilder()

        // Strip CSS side-effect imports (already injected into <head>)
        var code = file.content.replace(Regex("""import\s+['"][^'"]+\.css['"];?\s*"""), "")

        val matches = relativeImportRegex.findAll(code).toList()
        for (m in matches) {
            val resolved = resolveWithExtension(resolveRelativePath(entryPath, m.groupValues[1]), codeMap)
            if (resolved != null && resolved !in visited) {
                sb.append(bundleRelativeModules(resolved, codeMap, visited)).append("\n")
            }
        }
        // Strip local relative import statements once dependencies are concatenated, and strip export keywords if inlined
        if (matches.isNotEmpty()) {
            code = relativeImportRegex.replace(code, "")
        }
        if (visited.size > 1) {
            code = code.replace(Regex("""^\s*export\s+default\s+""", RegexOption.MULTILINE), "")
                .replace(Regex("""^\s*export\s+(?=(function|const|let|var|class)\b)""", RegexOption.MULTILINE), "")
        }
        sb.append("// --- ").append(entryPath).append(" ---\n")
        sb.append(code).append("\n")
        return sb.toString()
    }

    private fun resolveRelativePath(fromFile: String, relImport: String): String {
        val baseSegments = fromFile.split('/').dropLast(1).toMutableList()
        relImport.split('/').forEach { seg ->
            when (seg) {
                ".", "" -> Unit
                ".." -> if (baseSegments.isNotEmpty()) baseSegments.removeAt(baseSegments.lastIndex)
                else -> baseSegments.add(seg)
            }
        }
        return baseSegments.joinToString("/")
    }

    private fun existsWithOptionalExtensions(path: String, fileMap: Map<String, ProjectFileEntity>): Boolean {
        return resolveWithExtension(path, fileMap) != null
    }

    private fun resolveWithExtension(path: String, fileMap: Map<String, ProjectFileEntity>): String? {
        if (fileMap.containsKey(path)) return path
        val exts = listOf(".js", ".mjs", ".jsx", ".ts", ".tsx", ".css", "/index.js", "/index.jsx", "/index.ts")
        return exts.map { "$path$it" }.firstOrNull { fileMap.containsKey(it) }
    }

    private fun extractLineFromJsonError(message: String?): Int? {
        if (message == null) return null
        val match = Regex("line\\s+(\\d+)").find(message)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun issue(
        severity: IssueSeverity,
        filePath: String?,
        line: Int?,
        message: String,
        source: String
    ) = DiagnosticIssue(
        id = UUID.randomUUID().toString(),
        severity = severity,
        filePath = filePath,
        line = line,
        message = message,
        source = source
    )
}
