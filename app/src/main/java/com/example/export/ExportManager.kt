package com.example.export

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.ProjectEntity
import com.example.data.local.ProjectFileEntity
import com.example.data.model.TechStack
import com.example.data.repository.ProjectRepository
import com.example.data.security.PathValidator
import com.example.engine.PackageRegistryEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class ExportTarget(
    val title: String,
    val subtitle: String,
    val note: String
) {
    WEB_APP(
        title = "Web Application ZIP",
        subtitle = "Source code, package.json, lockfile & build instructions",
        note = "Standard portable web bundle (HTML/JS or React/Vite)."
    ),
    PWA_OFFLINE(
        title = "Offline PWA Package ZIP",
        subtitle = "Web manifest + Service Worker offline asset cache",
        note = "Installable offline web app. Note: A PWA is not a native Android APK."
    ),
    ANDROID_NATIVE(
        title = "Native Android (Kotlin + Compose) ZIP",
        subtitle = "Complete Gradle + Jetpack Compose Android source project",
        note = "Exports buildable Gradle source. Compile APK on workstation/CI via './gradlew assembleDebug'."
    ),
    CAPACITOR_ANDROID(
        title = "Web-to-Android (Capacitor) ZIP",
        subtitle = "Capacitor config, www/ assets & Android BridgeActivity wrapper",
        note = "Run 'npm install && npx cap sync android' and build APK with Gradle."
    )
}

data class ExportResult(
    val fileName: String,
    val fileCount: Int,
    val byteSize: Long,
    val target: ExportTarget
)

class ExportManager(
    private val context: Context,
    private val projectRepository: ProjectRepository
) {

    suspend fun importZipProject(uri: Uri): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        try {
            val rawName = resolveFileName(uri)?.removeSuffix(".zip")?.ifBlank { "Imported Project" }
                ?: "Imported Project"
            val importedFiles = linkedMapOf<String, String>()
            var totalBytes = 0L
            val maxImportBytes = 20L * 1024L * 1024L

            context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(stream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val cleanPath = stripSingleRootFolderIfNeeded(entry.name)
                            if (
                                !cleanPath.startsWith("node_modules/") &&
                                !cleanPath.startsWith(".git/") &&
                                isSupportedTextAsset(cleanPath)
                            ) {
                                val valid = PathValidator.normalizeAndValidate(cleanPath).getOrNull()
                                if (valid != null) {
                                    val buffer = ByteArrayOutputStream()
                                    val chunk = ByteArray(8192)
                                    var len = zis.read(chunk)
                                    while (len > 0) {
                                        totalBytes += len
                                        if (totalBytes > maxImportBytes) {
                                            return@withContext Result.failure(
                                                IllegalStateException("ZIP archive exceeds 20 MB text-source import limit.")
                                            )
                                        }
                                        buffer.write(chunk, 0, len)
                                        len = zis.read(chunk)
                                    }
                                    importedFiles[valid] = buffer.toString("UTF-8")
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected ZIP file."))

            if (importedFiles.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("No supported source files found inside ZIP."))
            }

            val detectedStack = detectStack(importedFiles.keys)
            val project = projectRepository.createProject(
                name = rawName,
                description = "Imported from ZIP (${importedFiles.size} files)",
                prompt = "Imported existing project",
                techStack = detectedStack,
                initialFiles = importedFiles
            )
            Result.success(project)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun exportToUri(
        projectId: String,
        target: ExportTarget,
        destinationUri: Uri
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        try {
            val payload = buildExportFiles(projectId, target).getOrThrow()
            var totalBytes = 0L
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                ZipOutputStream(out).use { zos ->
                    payload.files.forEach { (path, content) ->
                        zos.putNextEntry(ZipEntry(path))
                        val bytes = content.toByteArray(Charsets.UTF_8)
                        totalBytes += bytes.size
                        zos.write(bytes)
                        zos.closeEntry()
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Cannot write to destination URI."))

            Result.success(
                ExportResult(
                    fileName = payload.suggestedFileName,
                    fileCount = payload.files.size,
                    byteSize = totalBytes,
                    target = target
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun createShareableZip(projectId: String, target: ExportTarget): Result<Pair<File, ExportResult>> =
        withContext(Dispatchers.IO) {
            try {
                val payload = buildExportFiles(projectId, target).getOrThrow()
                val exportDir = File(context.filesDir, "exports").apply { mkdirs() }
                val outFile = File(exportDir, payload.suggestedFileName)
                var totalBytes = 0L
                FileOutputStream(outFile).use { fos ->
                    ZipOutputStream(fos).use { zos ->
                        payload.files.forEach { (path, content) ->
                            zos.putNextEntry(ZipEntry(path))
                            val bytes = content.toByteArray(Charsets.UTF_8)
                            totalBytes += bytes.size
                            zos.write(bytes)
                            zos.closeEntry()
                        }
                    }
                }
                Result.success(
                    outFile to ExportResult(
                        fileName = payload.suggestedFileName,
                        fileCount = payload.files.size,
                        byteSize = totalBytes,
                        target = target
                    )
                )
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    fun suggestedFileName(projectName: String, target: ExportTarget): String {
        val slug = projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "forge-project" }
        val suffix = when (target) {
            ExportTarget.WEB_APP -> "web"
            ExportTarget.PWA_OFFLINE -> "pwa"
            ExportTarget.ANDROID_NATIVE -> "android-compose"
            ExportTarget.CAPACITOR_ANDROID -> "capacitor-android"
        }
        return "$slug-$suffix.zip"
    }

    private data class ExportPayload(
        val suggestedFileName: String,
        val files: Map<String, String>
    )

    private suspend fun buildExportFiles(projectId: String, target: ExportTarget): Result<ExportPayload> {
        val project = projectRepository.getProject(projectId)
            ?: return Result.failure(IllegalArgumentException("Project not found"))
        val files = projectRepository.getFiles(projectId)
        val slug = project.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "forge-app" }
        val out = linkedMapOf<String, String>()

        when (target) {
            ExportTarget.WEB_APP -> {
                files.forEach { out[it.path] = it.content }
                ensurePackageFiles(files, out)
                out.putIfAbsent(
                    "README.md",
                    """
                    # ${project.name}

                    ${project.description}

                    ## Local Build & Run
                    ```bash
                    npm install
                    npm run dev
                    ```

                    ## Production Build
                    ```bash
                    npm run build
                    ```
                    """.trimIndent()
                )
            }

            ExportTarget.PWA_OFFLINE -> {
                files.forEach { out[it.path] = it.content }
                ensurePackageFiles(files, out)

                val assetPaths = files.map { "./${it.path}" }.filterNot { it.endsWith("package-lock.json") }
                val cacheAssetsJson = JSONArray(listOf("./", "./index.html") + assetPaths).toString(2).replace("\\/", "/")

                out["manifest.webmanifest"] = JSONObject().apply {
                    put("name", project.name)
                    put("short_name", project.name.take(12))
                    put("description", project.description.ifBlank { "Offline PWA built with ForgeLocal" })
                    put("start_url", "./index.html")
                    put("display", "standalone")
                    put("background_color", "#0b0e14")
                    put("theme_color", "#38bdf8")
                }.toString(2).replace("\\/", "/")

                out["sw.js"] = """
                    const CACHE_NAME = '$slug-pwa-v1';
                    const PRECACHE_ASSETS = $cacheAssetsJson;

                    self.addEventListener('install', (event) => {
                      event.waitUntil(
                        caches.open(CACHE_NAME).then((cache) => cache.addAll(PRECACHE_ASSETS))
                      );
                      self.skipWaiting();
                    });

                    self.addEventListener('activate', (event) => {
                      event.waitUntil(
                        caches.keys().then((keys) =>
                          Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
                        )
                      );
                      self.clients.claim();
                    });

                    self.addEventListener('fetch', (event) => {
                      event.respondWith(
                        caches.match(event.request).then((cached) => cached || fetch(event.request))
                      );
                    });
                """.trimIndent()

                val rawIndex = out["index.html"] ?: "<!DOCTYPE html><html><head></head><body></body></html>"
                val pwaHead = "<link rel=\"manifest\" href=\"./manifest.webmanifest\" />"
                val swScript = """
                    <script>
                    if ('serviceWorker' in navigator) {
                      window.addEventListener('load', () => navigator.serviceWorker.register('./sw.js'));
                    }
                    </script>
                """.trimIndent()
                var updatedIndex = if (!rawIndex.contains("manifest.webmanifest")) {
                    rawIndex.replaceFirst("</head>", "  $pwaHead\n</head>", ignoreCase = true)
                } else rawIndex
                if (!updatedIndex.contains("serviceWorker.register")) {
                    updatedIndex = updatedIndex.replaceFirst("</body>", "  $swScript\n</body>", ignoreCase = true)
                }
                out["index.html"] = updatedIndex

                out["README.md"] = """
                    # ${project.name} (Offline PWA)

                    This package includes `manifest.webmanifest` and `sw.js` for offline asset caching and browser installation.

                    **Important:** A Progressive Web App (PWA) is an installable web application and is **not** equivalent to a native Android APK.

                    ## Serve Locally
                    ```bash
                    npx serve .
                    ```
                """.trimIndent()
            }

            ExportTarget.ANDROID_NATIVE -> {
                val pkgId = "com.forgelocal.${slug.replace("-", "").take(18).ifEmpty { "app" }}"
                val existingKt = files.filter { it.path.endsWith(".kt") || it.path.endsWith(".kts") || it.path.endsWith(".xml") }
                if (existingKt.isNotEmpty() && project.techStack == TechStack.ANDROID_COMPOSE.name) {
                    files.forEach { out[it.path] = it.content }
                } else {
                    out["app/src/main/java/com/example/MainActivity.kt"] = """
                        package com.example

                        import android.os.Bundle
                        import androidx.activity.ComponentActivity
                        import androidx.activity.compose.setContent
                        import androidx.activity.enableEdgeToEdge
                        import androidx.compose.foundation.layout.*
                        import androidx.compose.material3.*
                        import androidx.compose.ui.Alignment
                        import androidx.compose.ui.Modifier
                        import androidx.compose.ui.unit.dp

                        class MainActivity : ComponentActivity() {
                            override fun onCreate(savedInstanceState: Bundle?) {
                                super.onCreate(savedInstanceState)
                                enableEdgeToEdge()
                                setContent {
                                    MaterialTheme(colorScheme = darkColorScheme()) {
                                        Surface(modifier = Modifier.fillMaxSize()) {
                                            Column(
                                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                                verticalArrangement = Arrangement.Center,
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text("${project.name}", style = MaterialTheme.typography.headlineMedium)
                                                Spacer(Modifier.height(8.dp))
                                                Text("${project.description.ifBlank { "Built with ForgeLocal" }}")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    """.trimIndent()
                }
                out.putIfAbsent("settings.gradle.kts", """
                    pluginManagement {
                        repositories {
                            google()
                            mavenCentral()
                            gradlePluginPortal()
                        }
                    }
                    dependencyResolutionManagement {
                        repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                        repositories {
                            google()
                            mavenCentral()
                        }
                    }
                    rootProject.name = "${project.name}"
                    include(":app")
                """.trimIndent())
                out.putIfAbsent("build.gradle.kts", """
                    plugins {
                        id("com.android.application") version "8.7.2" apply false
                        id("org.jetbrains.kotlin.android") version "2.0.21" apply false
                        id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
                    }
                """.trimIndent())
                out.putIfAbsent("gradle.properties", "org.gradle.jvmargs=-Xmx2048m\nandroid.useAndroidX=true\n")
                out.putIfAbsent("app/build.gradle.kts", """
                    plugins {
                        id("com.android.application")
                        id("org.jetbrains.kotlin.android")
                        id("org.jetbrains.kotlin.plugin.compose")
                    }
                    android {
                        namespace = "com.example"
                        compileSdk = 35
                        defaultConfig {
                            applicationId = "$pkgId"
                            minSdk = 24
                            targetSdk = 35
                            versionCode = 1
                            versionName = "1.0"
                        }
                        buildFeatures { compose = true }
                        compileOptions {
                            sourceCompatibility = JavaVersion.VERSION_17
                            targetCompatibility = JavaVersion.VERSION_17
                        }
                        kotlinOptions { jvmTarget = "17" }
                    }
                    dependencies {
                        implementation(platform("androidx.compose:compose-bom:2024.11.00"))
                        implementation("androidx.activity:activity-compose:1.9.3")
                        implementation("androidx.compose.material3:material3")
                        implementation("androidx.compose.ui:ui")
                    }
                """.trimIndent())
                out.putIfAbsent("app/src/main/AndroidManifest.xml", """
                    <?xml version="1.0" encoding="utf-8"?>
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                        <application
                            android:label="@string/app_name"
                            android:theme="@android:style/Theme.Material.NoActionBar">
                            <activity
                                android:name=".MainActivity"
                                android:exported="true">
                                <intent-filter>
                                    <action android:name="android.intent.action.MAIN" />
                                    <category android:name="android.intent.category.LAUNCHER" />
                                </intent-filter>
                            </activity>
                        </application>
                    </manifest>
                """.trimIndent())
                out.putIfAbsent("app/src/main/res/values/strings.xml", "<resources>\n    <string name=\"app_name\">${project.name}</string>\n</resources>\n")
                out["README.md"] = """
                    # ${project.name} — Native Android (Kotlin + Jetpack Compose)

                    ## Compilation Instructions
                    On-device APK compilation requires the Android SDK & Gradle toolchain.
                    Open this folder in Android Studio or run:
                    ```bash
                    ./gradlew assembleDebug
                    ```
                    The signed debug APK will be generated at `app/build/outputs/apk/debug/app-debug.apk`.
                """.trimIndent()
            }

            ExportTarget.CAPACITOR_ANDROID -> {
                val appId = "com.forgelocal.${slug.replace("-", "").take(18).ifEmpty { "webapp" }}"
                files.forEach { out["www/${it.path}"] = it.content }
                out["capacitor.config.json"] = JSONObject().apply {
                    put("appId", appId)
                    put("appName", project.name)
                    put("webDir", "www")
                    put("bundledWebRuntime", false)
                }.toString(2)
                out["package.json"] = JSONObject().apply {
                    put("name", slug)
                    put("version", "1.0.0")
                    put("dependencies", JSONObject().put("@capacitor/core", "^6.2.0").put("@capacitor/android", "^6.2.0"))
                    put("devDependencies", JSONObject().put("@capacitor/cli", "^6.2.0"))
                }.toString(2)
                out["android/app/src/main/AndroidManifest.xml"] = """
                    <?xml version="1.0" encoding="utf-8"?>
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                        <uses-permission android:name="android.permission.INTERNET" />
                        <application android:label="${project.name}" android:usesCleartextTraffic="true">
                            <activity android:name=".MainActivity" android:exported="true">
                                <intent-filter>
                                    <action android:name="android.intent.action.MAIN" />
                                    <category android:name="android.intent.category.LAUNCHER" />
                                </intent-filter>
                            </activity>
                        </application>
                    </manifest>
                """.trimIndent()
                out["android/app/src/main/java/${appId.replace('.', '/')}/MainActivity.java"] = """
                    package $appId;

                    import com.getcapacitor.BridgeActivity;

                    public class MainActivity extends BridgeActivity {}
                """.trimIndent()
                out["README.md"] = """
                    # ${project.name} — Capacitor Web-to-Android Project

                    ## Build APK Instructions
                    1. Install Node.js & Android SDK on your workstation.
                    2. Run:
                    ```bash
                    npm install
                    npx cap sync android
                    cd android && ./gradlew assembleDebug
                    ```
                """.trimIndent()
            }
        }

        return Result.success(ExportPayload(suggestedFileName(project.name, target), out))
    }

    private fun ensurePackageFiles(files: List<ProjectFileEntity>, out: MutableMap<String, String>) {
        if (!out.containsKey("package.json") || !out.containsKey("package-lock.json")) {
            val pkg = PackageRegistryEngine.inspectAndInstall(files)
            out.putIfAbsent("package.json", pkg.updatedPackageJson)
            out.putIfAbsent("package-lock.json", pkg.generatedLockfileJson)
        }
    }

    private fun stripSingleRootFolderIfNeeded(name: String): String {
        val clean = name.replace('\\', '/').trimStart('/')
        return clean
    }

    private fun isSupportedTextAsset(path: String): Boolean {
        val lower = path.lowercase()
        val exts = listOf(
            ".html", ".htm", ".css", ".scss", ".js", ".mjs", ".jsx", ".ts", ".tsx",
            ".json", ".webmanifest", ".md", ".txt", ".kt", ".kts", ".xml", ".java",
            ".gradle", ".properties", ".svg"
        )
        return exts.any { lower.endsWith(it) }
    }

    private fun detectStack(paths: Set<String>): TechStack {
        return when {
            paths.any { it.endsWith(".kt") || it.endsWith(".kts") } -> TechStack.ANDROID_COMPOSE
            paths.any { it.endsWith(".jsx") || it.endsWith(".tsx") || it.contains("vite.config") } -> TechStack.REACT_VITE
            else -> TechStack.HTML_JS
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx)
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
