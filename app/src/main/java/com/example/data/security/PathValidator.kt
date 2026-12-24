package com.example.data.security

object PathValidator {
    private val INVALID_CHARS = Regex("[\\u0000-\\u001F<>:\"|?*]")

    fun normalizeAndValidate(rawPath: String): Result<String> {
        var trimmed = rawPath.trim().replace('\\', '/')
        while (trimmed.startsWith("./")) {
            trimmed = trimmed.removePrefix("./")
        }
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("File path cannot be empty."))
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("~")) {
            return Result.failure(IllegalArgumentException("Absolute or home paths are not permitted: $rawPath"))
        }
        if (INVALID_CHARS.containsMatchIn(trimmed)) {
            return Result.failure(IllegalArgumentException("Path contains illegal characters: $rawPath"))
        }

        val segments = trimmed.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            return Result.failure(IllegalArgumentException("Invalid file path: $rawPath"))
        }
        for (segment in segments) {
            if (segment == "." || segment == "..") {
                return Result.failure(IllegalArgumentException("Directory traversal is prohibited: $rawPath"))
            }
            if (segment == ".git" || segment == ".env" || segment == "node_modules") {
                // Allow reading/writing package files, disallow .git internal tampering
                if (segment == ".git") {
                    return Result.failure(IllegalArgumentException("Direct .git directory modification is blocked: $rawPath"))
                }
            }
        }
        return Result.success(segments.joinToString("/"))
    }

    fun inferLanguage(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".html") || lower.endsWith(".htm") -> "html"
            lower.endsWith(".css") || lower.endsWith(".scss") -> "css"
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "javascript"
            lower.endsWith(".jsx") -> "jsx"
            lower.endsWith(".ts") -> "typescript"
            lower.endsWith(".tsx") -> "tsx"
            lower.endsWith(".json") || lower.endsWith(".webmanifest") -> "json"
            lower.endsWith(".kt") || lower.endsWith(".kts") -> "kotlin"
            lower.endsWith(".xml") -> "xml"
            lower.endsWith(".md") -> "markdown"
            else -> "text"
        }
    }
}
