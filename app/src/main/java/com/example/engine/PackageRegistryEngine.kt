package com.example.engine

import com.example.data.local.ProjectFileEntity
import org.json.JSONObject

data class PackageInstallResult(
    val updatedPackageJson: String,
    val generatedLockfileJson: String,
    val installedPackages: List<String>,
    val logs: List<String>
)

object PackageRegistryEngine {

    private val knownVersions = mapOf(
        "react" to "18.3.1",
        "react-dom" to "18.3.1",
        "vite" to "5.4.11",
        "@vitejs/plugin-react" to "4.3.4",
        "lucide-react" to "0.460.0",
        "clsx" to "2.1.1",
        "dayjs" to "1.11.13",
        "marked" to "15.0.0",
        "mathjs" to "13.2.3",
        "chart.js" to "4.4.7",
        "canvas-confetti" to "1.9.3",
        "zustand" to "5.0.2",
        "tailwindcss" to "3.4.16"
    )

    private val esImportRegex = Regex("""import\s+(?:[\s\S]*?\s+from\s+)?['"]([^'"./][^'"]*)['"]""")

    fun detectExternalImports(files: List<ProjectFileEntity>): Set<String> {
        val detected = linkedSetOf<String>()
        files.filter {
            it.path.endsWith(".js") || it.path.endsWith(".mjs") ||
                it.path.endsWith(".jsx") || it.path.endsWith(".ts") || it.path.endsWith(".tsx")
        }.forEach { file ->
            esImportRegex.findAll(file.content).forEach { match ->
                val rawSpec = match.groupValues[1]
                val pkgName = if (rawSpec.startsWith("@")) {
                    rawSpec.split('/').take(2).joinToString("/")
                } else {
                    rawSpec.substringBefore('/')
                }
                if (pkgName.isNotBlank() && !pkgName.startsWith("http")) {
                    detected.add(pkgName)
                }
            }
        }
        return detected
    }

    fun inspectAndInstall(
        files: List<ProjectFileEntity>,
        requestedPackages: List<String> = emptyList()
    ): PackageInstallResult {
        val logs = mutableListOf<String>()
        val pkgFile = files.firstOrNull { it.path == "package.json" }
        val rootJson = runCatching {
            if (pkgFile != null) JSONObject(pkgFile.content) else defaultPackageJson()
        }.getOrElse {
            logs += "WARN: Invalid package.json repaired to valid manifest."
            defaultPackageJson()
        }

        val deps = rootJson.optJSONObject("dependencies") ?: JSONObject().also {
            rootJson.put("dependencies", it)
        }
        val devDeps = rootJson.optJSONObject("devDependencies") ?: JSONObject()

        val needed = linkedSetOf<String>()
        needed.addAll(requestedPackages.map { it.trim() }.filter { it.isNotBlank() })
        needed.addAll(detectExternalImports(files))

        val newlyInstalled = mutableListOf<String>()
        for (pkg in needed) {
            val cleanPkg = pkg.substringBeforeLast("@").ifEmpty { pkg }
            if (!deps.has(cleanPkg) && !devDeps.has(cleanPkg)) {
                val version = knownVersions[cleanPkg] ?: "latest"
                val semver = if (version == "latest") "latest" else "^$version"
                deps.put(cleanPkg, semver)
                newlyInstalled += "$cleanPkg@$semver"
                logs += "+ $cleanPkg@$semver (resolved for ESM importmap & package.json)"
            }
        }

        if (newlyInstalled.isEmpty()) {
            logs += "All declared and imported packages are already satisfied."
        }

        val lockJson = buildLockfile(rootJson)
        return PackageInstallResult(
            updatedPackageJson = rootJson.toString(2),
            generatedLockfileJson = lockJson,
            installedPackages = newlyInstalled,
            logs = logs
        )
    }

    fun buildImportMapJson(files: List<ProjectFileEntity>): String? {
        val pkgFile = files.firstOrNull { it.path == "package.json" } ?: return null
        val root = runCatching { JSONObject(pkgFile.content) }.getOrNull() ?: return null
        val deps = root.optJSONObject("dependencies") ?: return null
        if (deps.length() == 0) return null

        val imports = JSONObject()
        val keys = deps.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val ver = deps.optString(name, "latest").removePrefix("^").removePrefix("~")
            val cdnUrl = if (ver == "latest" || ver.isBlank()) {
                "https://esm.sh/$name"
            } else {
                "https://esm.sh/$name@$ver"
            }
            imports.put(name, cdnUrl)
            imports.put("$name/", "$cdnUrl/")
        }
        return JSONObject().put("imports", imports).toString(2)
    }

    private fun buildLockfile(packageJson: JSONObject): String {
        val name = packageJson.optString("name", "forge-app")
        val version = packageJson.optString("version", "1.0.0")
        val packagesObj = JSONObject()
        packagesObj.put(
            "",
            JSONObject().apply {
                put("name", name)
                put("version", version)
                packageJson.optJSONObject("dependencies")?.let { put("dependencies", it) }
                packageJson.optJSONObject("devDependencies")?.let { put("devDependencies", it) }
            }
        )
        listOf("dependencies", "devDependencies").forEach { section ->
            val obj = packageJson.optJSONObject(section) ?: return@forEach
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val rawVer = obj.optString(pkg).removePrefix("^").removePrefix("~")
                val resolvedVer = if (rawVer.isBlank() || rawVer == "latest") {
                    knownVersions[pkg] ?: "1.0.0"
                } else {
                    rawVer
                }
                packagesObj.put(
                    "node_modules/$pkg",
                    JSONObject().apply {
                        put("version", resolvedVer)
                        put("resolved", "https://registry.npmjs.org/$pkg/-/${pkg.substringAfterLast('/')}-$resolvedVer.tgz")
                    }
                )
            }
        }
        return JSONObject().apply {
            put("name", name)
            put("version", version)
            put("lockfileVersion", 3)
            put("requires", true)
            put("packages", packagesObj)
        }.toString(2).replace("\\/", "/")
    }

    private fun defaultPackageJson(): JSONObject = JSONObject().apply {
        put("name", "forge-web-app")
        put("version", "1.0.0")
        put("private", true)
        put("type", "module")
        put(
            "scripts",
            JSONObject().apply {
                put("dev", "vite")
                put("build", "vite build")
            }
        )
        put("dependencies", JSONObject())
    }
}
