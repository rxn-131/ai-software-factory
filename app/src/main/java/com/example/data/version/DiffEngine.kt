package com.example.data.version

import com.example.data.model.DiffLine
import com.example.data.model.DiffLineType
import com.example.data.model.FileChangeType
import com.example.data.model.FileDiff

object DiffEngine {

    fun computeProjectDiff(
        baseFiles: Map<String, String>,
        targetFiles: Map<String, String>
    ): List<FileDiff> {
        val allPaths = (baseFiles.keys + targetFiles.keys).sorted()
        return allPaths.mapNotNull { path ->
            val oldContent = baseFiles[path]
            val newContent = targetFiles[path]
            when {
                oldContent == null && newContent != null -> {
                    val lines = newContent.lines().mapIndexed { idx, line ->
                        DiffLine(DiffLineType.ADDED, null, idx + 1, line)
                    }
                    FileDiff(path, FileChangeType.ADDED, lines.size, 0, lines)
                }
                oldContent != null && newContent == null -> {
                    val lines = oldContent.lines().mapIndexed { idx, line ->
                        DiffLine(DiffLineType.REMOVED, idx + 1, null, line)
                    }
                    FileDiff(path, FileChangeType.DELETED, 0, lines.size, lines)
                }
                oldContent != null && newContent != null && oldContent != newContent -> {
                    val lines = computeLineDiff(oldContent.lines(), newContent.lines())
                    val added = lines.count { it.type == DiffLineType.ADDED }
                    val removed = lines.count { it.type == DiffLineType.REMOVED }
                    FileDiff(path, FileChangeType.MODIFIED, added, removed, lines)
                }
                else -> null
            }
        }
    }

    private fun computeLineDiff(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        // Bound DP matrix size for huge generated files while staying exact for typical source files
        if (oldLines.size * newLines.size > 250_000) {
            val out = mutableListOf<DiffLine>()
            oldLines.forEachIndexed { idx, l -> out.add(DiffLine(DiffLineType.REMOVED, idx + 1, null, l)) }
            newLines.forEachIndexed { idx, l -> out.add(DiffLine(DiffLineType.ADDED, null, idx + 1, l)) }
            return out
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val result = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                result.add(DiffLine(DiffLineType.CONTEXT, i + 1, j + 1, oldLines[i]))
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                result.add(DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i]))
                i++
            } else {
                result.add(DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j]))
                j++
            }
        }
        while (i < m) {
            result.add(DiffLine(DiffLineType.REMOVED, i + 1, null, oldLines[i]))
            i++
        }
        while (j < n) {
            result.add(DiffLine(DiffLineType.ADDED, null, j + 1, newLines[j]))
            j++
        }
        return result
    }
}
