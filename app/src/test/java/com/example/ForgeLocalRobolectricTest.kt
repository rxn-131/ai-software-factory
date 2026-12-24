package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.TechStack
import com.example.export.ExportTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ForgeLocalRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `dashboard renders and creates blank project into workspace`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dashboard_prompt_input").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_models_pill").assertIsDisplayed()

        // Navigate to Model Manager and verify local models catalog renders
        composeRule.onNodeWithTag("dashboard_models_pill").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("models_back_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Qwen3 0.6B (LiteRT-LM)").assertIsDisplayed()
        composeRule.onNodeWithTag("models_back_button").performClick()
        composeRule.waitForIdle()

        // Create blank project via dialog
        composeRule.onNodeWithTag("dashboard_new_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Project Name").performTextInput("Calculator Studio")
        composeRule.onNodeWithText("Create").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("topbar_build_button").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify workspace screen opens with editor and build controls
        composeRule.onNodeWithTag("topbar_build_button").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_export_button").assertIsDisplayed()
    }

    @Test
    fun `end to end project persistence snapshot rollback and multi-target zip exports`() {
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<ForgeLocalApplication>()
            val repo = app.container.projectRepository
            val exportManager = app.container.exportManager

            val calcFiles = mapOf(
                "package.json" to """{"name":"calc-app","version":"1.0.0","dependencies":{}}""",
                "index.html" to """<!DOCTYPE html><html><head><link rel="stylesheet" href="./styles.css"/></head><body><div id="display">0</div><button onclick="press('1')">1</button><script src="./app.js"></script></body></html>""",
                "styles.css" to """body { background: #0b0e14; color: #fff; }""",
                "app.js" to """function press(v){ document.getElementById('display').textContent = v; }"""
            )

            val project = repo.createProject(
                name = "Responsive Calculator",
                description = "Calculator web app",
                prompt = "Create a responsive calculator web application with a modern interface.",
                techStack = TechStack.HTML_JS,
                initialFiles = calcFiles
            )

            val v1 = repo.createSnapshot(project.id, "v1.0 Working Calc", "Verified calculator", isAuto = false, isVerifiedWorking = true)
            repo.writeFile(project.id, "app.js", "function press(v){ /* broken */ ")
            val afterEditFiles = repo.getFiles(project.id)
            val brokenAppJs = afterEditFiles.firstOrNull { it.path == "app.js" }
            assertTrue("Expected app.js after writeFile, got ${afterEditFiles.map { it.path }}", brokenAppJs != null && brokenAppJs.content.contains("broken"))

            // Restore v1 snapshot and verify rollback succeeds
            val restored = repo.restoreSnapshot(project.id, v1.id)
            assertTrue("Restore failed: ${restored.exceptionOrNull()}", restored.isSuccess)
            val afterRestoreFiles = repo.getFiles(project.id)
            val restoredAppJs = afterRestoreFiles.firstOrNull { it.path == "app.js" }
            assertTrue("Expected restored app.js, got ${afterRestoreFiles.map { it.path }}", restoredAppJs != null && restoredAppJs.content.contains("document.getElementById"))

            // Verify all 4 export targets produce valid ZIP archives
            for (target in ExportTarget.entries) {
                val (zipFile, exportRes) = exportManager.createShareableZip(project.id, target).getOrThrow()
                assertTrue(zipFile.exists() && exportRes.byteSize > 0)
                ZipFile(zipFile).use { zf ->
                    val names = zf.entries().asSequence().map { it.name }.toSet()
                    when (target) {
                        ExportTarget.WEB_APP -> {
                            assertTrue("index.html" in names)
                            assertTrue("package.json" in names)
                            assertTrue("package-lock.json" in names)
                        }
                        ExportTarget.PWA_OFFLINE -> {
                            assertTrue("manifest.webmanifest" in names)
                            assertTrue("sw.js" in names)
                        }
                        ExportTarget.ANDROID_NATIVE -> {
                            assertTrue("app/build.gradle.kts" in names)
                            assertTrue("app/src/main/java/com/example/MainActivity.kt" in names)
                        }
                        ExportTarget.CAPACITOR_ANDROID -> {
                            assertTrue("capacitor.config.json" in names)
                            assertTrue("www/index.html" in names)
                        }
                    }
                }
            }

            // Verify ZIP re-import works cleanly
            val (webZip, _) = exportManager.createShareableZip(project.id, ExportTarget.WEB_APP).getOrThrow()
            val imported = exportManager.importZipProject(Uri.fromFile(webZip)).getOrThrow()
            assertEquals(TechStack.HTML_JS.name, imported.techStack)
            assertTrue(repo.getFiles(imported.id).any { it.path == "index.html" })

            // Clean up test file
            webZip.delete()
        }
    }
}
