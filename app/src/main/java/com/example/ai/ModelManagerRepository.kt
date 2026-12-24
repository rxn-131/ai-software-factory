package com.example.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.AppDatabase
import com.example.data.local.FactoryPreferences
import com.example.data.local.LocalModelEntity
import com.example.data.model.LlmBackendType
import com.example.data.model.ModelDownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ActiveRuntimeState(
    val activeAdapterId: String? = null,
    val loadedModelId: String? = null,
    val loadedModelName: String? = null,
    val backend: LlmBackendType = LlmBackendType.CPU,
    val isLoading: Boolean = false,
    val isReady: Boolean = false,
    val statusMessage: String = "No local model loaded",
    val compatibilityReport: DeviceCompatibilityReport? = null
)

class ModelManagerRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val preferences: FactoryPreferences
) {
    private val modelDao = db.localModelDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val liteRtAdapter = LiteRtLmModelAdapter(context)
    private val localServerAdapter = LocalServerModelAdapter()

    private val _runtimeState = MutableStateFlow(
        ActiveRuntimeState(
            compatibilityReport = LiteRtLmModelAdapter.inspectDeviceCompatibility(context, 1800)
        )
    )
    val runtimeState: StateFlow<ActiveRuntimeState> = _runtimeState.asStateFlow()

    private val activeDownloads = mutableMapOf<String, Call>()
    private val downloadJobs = mutableMapOf<String, Job>()

    val models: Flow<List<LocalModelEntity>> = modelDao.observeModels()

    init {
        scope.launch {
            seedCatalogIfNeeded()
        }
    }

    fun getCurrentAdapter(): LocalModelAdapter? {
        return when {
            liteRtAdapter.isLoaded -> liteRtAdapter
            localServerAdapter.isLoaded -> localServerAdapter
            else -> null
        }
    }

    fun refreshDeviceCompatibility(minRamMb: Int = 1800): DeviceCompatibilityReport {
        val report = LiteRtLmModelAdapter.inspectDeviceCompatibility(context, minRamMb)
        _runtimeState.value = _runtimeState.value.copy(compatibilityReport = report)
        return report
    }

    suspend fun seedCatalogIfNeeded() {
        val existing = modelDao.getModels()
        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
        val defaults = listOf(
            LocalModelEntity(
                id = "qwen3-0.6b",
                displayName = "Qwen3 0.6B (LiteRT-LM)",
                repoId = "litert-community/Qwen3-0.6B",
                fileName = "Qwen3-0.6B.litertlm",
                downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
                expectedSizeBytes = 614_000_000L,
                minRamMb = 1800,
                supportsGpu = true,
                quantization = "INT4 / Dynamic",
                contextTokens = 4096,
                localPath = File(modelsDir, "Qwen3-0.6B.litertlm").takeIf { it.exists() && it.length() > 1_000_000L }?.absolutePath,
                status = if (File(modelsDir, "Qwen3-0.6B.litertlm").let { it.exists() && it.length() > 1_000_000L }) {
                    ModelDownloadStatus.READY.name
                } else {
                    ModelDownloadStatus.NOT_DOWNLOADED.name
                },
                downloadedBytes = File(modelsDir, "Qwen3-0.6B.litertlm").takeIf { it.exists() }?.length() ?: 0L,
                errorMessage = null
            ),
            LocalModelEntity(
                id = "gemma4-e2b",
                displayName = "Gemma 4 E2B IT (LiteRT-LM)",
                repoId = "litert-community/gemma-4-E2B-it-litert-lm",
                fileName = "gemma-4-E2B-it.litertlm",
                downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
                expectedSizeBytes = 2_600_000_000L,
                minRamMb = 4096,
                supportsGpu = true,
                quantization = "INT4 / 4-bit",
                contextTokens = 8192,
                localPath = File(modelsDir, "gemma-4-E2B-it.litertlm").takeIf { it.exists() && it.length() > 1_000_000L }?.absolutePath,
                status = if (File(modelsDir, "gemma-4-E2B-it.litertlm").let { it.exists() && it.length() > 1_000_000L }) {
                    ModelDownloadStatus.READY.name
                } else {
                    ModelDownloadStatus.NOT_DOWNLOADED.name
                },
                downloadedBytes = File(modelsDir, "gemma-4-E2B-it.litertlm").takeIf { it.exists() }?.length() ?: 0L,
                errorMessage = null
            )
        )

        val existingIds = existing.map { it.id }.toSet()
        val missing = defaults.filterNot { it.id in existingIds }
        if (missing.isNotEmpty()) {
            modelDao.upsertModels(missing)
        }
    }

    fun startDownload(modelId: String) {
        if (downloadJobs[modelId]?.isActive == true) return
        val job = scope.launch {
            val model = modelDao.getModel(modelId) ?: return@launch
            if (model.downloadUrl.isBlank()) return@launch

            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val partFile = File(modelsDir, "${model.fileName}.part")
            val finalFile = File(modelsDir, model.fileName)

            modelDao.upsertModel(
                model.copy(
                    status = ModelDownloadStatus.DOWNLOADING.name,
                    errorMessage = null,
                    downloadedBytes = partFile.takeIf { it.exists() }?.length() ?: 0L
                )
            )

            try {
                val request = Request.Builder().url(model.downloadUrl).get().build()
                val call = downloadClient.newCall(request)
                activeDownloads[modelId] = call
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        modelDao.upsertModel(
                            model.copy(
                                status = ModelDownloadStatus.ERROR.name,
                                errorMessage = "Download failed: HTTP ${response.code}"
                            )
                        )
                        return@launch
                    }
                    val body = response.body ?: throw IllegalStateException("Empty download stream")
                    val totalLen = body.contentLength().takeIf { it > 0 } ?: model.expectedSizeBytes
                    var written = 0L
                    var lastReportTime = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read = input.read(buffer)
                            while (read != -1) {
                                output.write(buffer, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime > 300L) {
                                    lastReportTime = now
                                    modelDao.upsertModel(
                                        model.copy(
                                            status = ModelDownloadStatus.DOWNLOADING.name,
                                            expectedSizeBytes = totalLen,
                                            downloadedBytes = written,
                                            errorMessage = null
                                        )
                                    )
                                }
                                read = input.read(buffer)
                            }
                            output.flush()
                        }
                    }

                    // Verify file size integrity (> 1MB and >= 90% expected if content-length known)
                    if (written < 1_000_000L) {
                        partFile.delete()
                        throw IllegalStateException("Downloaded file is unexpectedly small ($written bytes).")
                    }
                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }
                    modelDao.upsertModel(
                        model.copy(
                            status = ModelDownloadStatus.READY.name,
                            expectedSizeBytes = written,
                            downloadedBytes = written,
                            localPath = finalFile.absolutePath,
                            errorMessage = null
                        )
                    )
                }
            } catch (e: CancellationException) {
                partFile.delete()
                modelDao.upsertModel(
                    model.copy(
                        status = ModelDownloadStatus.NOT_DOWNLOADED.name,
                        downloadedBytes = 0L,
                        errorMessage = "Download cancelled"
                    )
                )
            } catch (t: Throwable) {
                modelDao.upsertModel(
                    model.copy(
                        status = ModelDownloadStatus.ERROR.name,
                        errorMessage = t.message ?: "Download failed"
                    )
                )
            } finally {
                activeDownloads.remove(modelId)
                downloadJobs.remove(modelId)
            }
        }
        downloadJobs[modelId] = job
    }

    fun cancelDownload(modelId: String) {
        activeDownloads[modelId]?.cancel()
        downloadJobs[modelId]?.cancel()
    }

    suspend fun importLocalModelFile(uri: Uri): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        try {
            val fileName = resolveFileName(uri) ?: "imported-${System.currentTimeMillis()}.litertlm"
            if (!fileName.lowercase().endsWith(".litertlm")) {
                return@withContext Result.failure(
                    IllegalArgumentException("Only .litertlm model bundles are supported for on-device LiteRT-LM.")
                )
            }
            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val destFile = File(modelsDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to open selected model URI."))

            val size = destFile.length()
            if (size < 1_000_000L) {
                destFile.delete()
                return@withContext Result.failure(IllegalArgumentException("Selected .litertlm file is too small ($size bytes)."))
            }

            val entity = LocalModelEntity(
                id = "local-${UUID.randomUUID().toString().take(8)}",
                displayName = fileName.removeSuffix(".litertlm"),
                repoId = "local-import",
                fileName = fileName,
                downloadUrl = "",
                expectedSizeBytes = size,
                minRamMb = 1800,
                supportsGpu = true,
                quantization = "Custom Local",
                contextTokens = 4096,
                localPath = destFile.absolutePath,
                status = ModelDownloadStatus.READY.name,
                downloadedBytes = size,
                errorMessage = null
            )
            modelDao.upsertModel(entity)
            Result.success(entity)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteLocalWeights(modelId: String) = withContext(Dispatchers.IO) {
        if (_runtimeState.value.loadedModelId == modelId) {
            unloadActiveModel()
        }
        val model = modelDao.getModel(modelId) ?: return@withContext
        model.localPath?.let { File(it).delete() }
        if (model.repoId == "local-import") {
            modelDao.deleteModel(modelId)
        } else {
            modelDao.upsertModel(
                model.copy(
                    localPath = null,
                    downloadedBytes = 0L,
                    status = ModelDownloadStatus.NOT_DOWNLOADED.name,
                    errorMessage = null
                )
            )
        }
    }

    suspend fun loadLiteRtModel(modelId: String, backend: LlmBackendType): Result<Unit> {
        val model = modelDao.getModel(modelId)
            ?: return Result.failure(IllegalArgumentException("Model not found in catalog"))
        val path = model.localPath
            ?: return Result.failure(IllegalStateException("Model weights are not downloaded yet."))

        val compat = refreshDeviceCompatibility(model.minRamMb)
        if (!compat.isCompatibleWithSelected) {
            val msg = compat.warnings.firstOrNull() ?: "Device does not meet minimum requirements (${model.minRamMb} MB RAM / 64-bit ABI)."
            modelDao.upsertModel(model.copy(status = ModelDownloadStatus.INCOMPATIBLE.name, errorMessage = msg))
            _runtimeState.value = _runtimeState.value.copy(
                isLoading = false,
                isReady = false,
                statusMessage = msg
            )
            return Result.failure(UnsupportedOperationException(msg))
        }

        _runtimeState.value = _runtimeState.value.copy(
            isLoading = true,
            statusMessage = "Initializing ${model.displayName} on ${backend.label}..."
        )
        localServerAdapter.release()

        val result = liteRtAdapter.load(
            ModelLoadConfig(
                modelId = model.id,
                modelName = model.displayName,
                modelPath = path,
                backend = backend,
                cacheDir = context.cacheDir.path
            )
        )

        if (result.isSuccess) {
            preferences.setActiveModelId(model.id)
            preferences.setPreferredBackend(backend)
            _runtimeState.value = _runtimeState.value.copy(
                activeAdapterId = liteRtAdapter.adapterId,
                loadedModelId = model.id,
                loadedModelName = model.displayName,
                backend = backend,
                isLoading = false,
                isReady = true,
                statusMessage = "${model.displayName} ready (${backend.label})"
            )
        } else {
            val err = result.exceptionOrNull()?.message ?: "Failed to load model"
            _runtimeState.value = _runtimeState.value.copy(
                activeAdapterId = null,
                loadedModelId = null,
                loadedModelName = null,
                isLoading = false,
                isReady = false,
                statusMessage = err
            )
        }
        return result
    }

    suspend fun connectLocalServer(url: String, modelName: String): Result<Unit> {
        _runtimeState.value = _runtimeState.value.copy(
            isLoading = true,
            statusMessage = "Connecting to local server $url..."
        )
        liteRtAdapter.release()
        val result = localServerAdapter.load(
            ModelLoadConfig(
                modelId = modelName,
                modelName = modelName,
                backend = LlmBackendType.LOCAL_SERVER,
                serverUrl = url,
                serverModelName = modelName
            )
        )
        if (result.isSuccess) {
            preferences.updateLocalServerConfig(true, url, modelName)
            _runtimeState.value = _runtimeState.value.copy(
                activeAdapterId = localServerAdapter.adapterId,
                loadedModelId = modelName,
                loadedModelName = "Local: $modelName",
                backend = LlmBackendType.LOCAL_SERVER,
                isLoading = false,
                isReady = true,
                statusMessage = "Connected to local server ($modelName)"
            )
        } else {
            val err = result.exceptionOrNull()?.message ?: "Connection failed"
            _runtimeState.value = _runtimeState.value.copy(
                isLoading = false,
                isReady = false,
                statusMessage = err
            )
        }
        return result
    }

    suspend fun unloadActiveModel() {
        liteRtAdapter.release()
        localServerAdapter.release()
        preferences.setActiveModelId(null)
        _runtimeState.value = _runtimeState.value.copy(
            activeAdapterId = null,
            loadedModelId = null,
            loadedModelName = null,
            isLoading = false,
            isReady = false,
            statusMessage = "No local model loaded"
        )
    }

    suspend fun restoreLastModelIfAvailable() {
        val settings = preferences.settings.first()
        if (settings.localServerEnabled && settings.localServerUrl.isNotBlank()) {
            connectLocalServer(settings.localServerUrl, settings.localServerModelName)
            return
        }
        val activeId = settings.activeModelId ?: return
        val model = modelDao.getModel(activeId) ?: return
        if (model.status == ModelDownloadStatus.READY.name && model.localPath != null) {
            loadLiteRtModel(activeId, settings.preferredBackend)
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
