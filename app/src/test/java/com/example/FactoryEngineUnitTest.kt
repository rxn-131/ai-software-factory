package com.example

import com.example.data.local.ProjectFileEntity
import com.example.data.model.FileChangeType
import com.example.data.model.TechStack
import com.example.data.security.PathValidator
import com.example.data.version.DiffEngine
import com.example.engine.PackageRegistryEngine
import com.example.engine.ProjectBuildEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FactoryEngineUnitTest {

    @Test
    fun `path validator blocks directory traversal and absolute paths`() {
        assertTrue(PathValidator.normalizeAndValidate("../secret.txt").isFailure)
        assertTrue(PathValidator.normalizeAndValidate("/etc/passwd").isFailure)
        assertTrue(PathValidator.normalizeAndValidate(".git/config").isFailure)
        assertTrue(PathValidator.normalizeAndValidate("src/../../hack.js").isFailure)

        val valid = PathValidator.normalizeAndValidate("./src/components/Calc.js")
        assertTrue(valid.isSuccess)
        assertEquals("src/components/Calc.js", valid.getOrThrow())
    }

    @Test
    fun `build engine detects syntax errors and missing imports then passes when fixed`() {
        val brokenFiles = listOf(
            ProjectFileEntity("1", "p1", "package.json", """{"name":"calc","dependencies":{}}""", "json", 0L),
            ProjectFileEntity("2", "p1", "index.html", """<html><head></head><body><script src="./app.js"></script></body></html>""", "html", 0L),
            ProjectFileEntity("3", "p1", "app.js", """function add(a, b) { return a + b; """, "javascript", 0L)
        )
        val failOutcome = ProjectBuildEngine.buildProject("Calculator", TechStack.HTML_JS, brokenFiles)
        assertFalse("Expected unclosed brace to fail build", failOutcome.success)
        assertTrue(failOutcome.diagnostics.any { it.filePath == "app.js" })

        val fixedFiles = brokenFiles.map {
            if (it.path == "app.js") it.copy(content = "function add(a, b) { return a + b; }") else it
        }
        val passOutcome = ProjectBuildEngine.buildProject("Calculator", TechStack.HTML_JS, fixedFiles)
        assertTrue("Expected valid calculator build to pass", passOutcome.success)
        assertNotNull(passOutcome.compiledPreviewHtml)
        assertTrue(passOutcome.compiledPreviewHtml!!.contains("function add"))
    }

    @Test
    fun `package registry detects external imports and generates lockfile`() {
        val files = listOf(
            ProjectFileEntity("1", "p1", "package.json", """{"name":"calc","version":"1.0.0","dependencies":{}}""", "json", 0L),
            ProjectFileEntity("2", "p1", "app.js", """import { evaluate } from 'mathjs'; console.log(evaluate('2+2'));""", "javascript", 0L)
        )
        val res = PackageRegistryEngine.inspectAndInstall(files)
        assertTrue(res.installedPackages.any { it.startsWith("mathjs@") })
        assertTrue(res.updatedPackageJson.contains("mathjs"))
        assertTrue(res.generatedLockfileJson.contains("node_modules/mathjs"))
    }

    @Test
    fun `diff engine computes added modified and deleted file hunks`() {
        val base = mapOf("a.js" to "line1\nline2", "old.txt" to "bye")
        val target = mapOf("a.js" to "line1\nline2_changed\nline3", "new.txt" to "hello")
        val diffs = DiffEngine.computeProjectDiff(base, target)
        assertEquals(3, diffs.size)
        assertEquals(FileChangeType.MODIFIED, diffs.first { it.path == "a.js" }.changeType)
        assertEquals(FileChangeType.ADDED, diffs.first { it.path == "new.txt" }.changeType)
        assertEquals(FileChangeType.DELETED, diffs.first { it.path == "old.txt" }.changeType)
    }
}
