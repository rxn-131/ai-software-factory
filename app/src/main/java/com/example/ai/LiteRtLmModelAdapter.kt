package com.example.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.example.data.model.LlmBackendType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * On-device LLM adapter backed by Google LiteRT-LM (`com.google.ai.edge.litertlm`).
 * Enforces single-thread executor ownership for Engine & Conversation lifecycle.
 */
class LiteRtLmModelAdapter(
    private val context: Context
) : LocalModelAdapter {

    override val adapterId: String = "litert-lm"
    override val displayName: String = "LiteRT-LM On-Device Runtime"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LiteRtLmEngineThread").apply { isDaemon = true }
    }
    private val engineDispatcher = executor.asCoroutineDispatcher()
    private val lifecycleMutex = Mutex()

    private var engine: Engine? = null
    private var activeConversation: Conversation? = null
    private var currentModelId: String? = null
    private var currentModelPath: String? = null
    @Volatile
    private var isGenerating: Boolean = false

    override val isLoaded: Boolean
        get() = engine != null

    override val loadedModelId: String?
        get() = currentModelId

    override suspend fun load(config: ModelLoadConfig): Result<Unit> = lifecycleMutex.withLock {
        val path = config.modelPath
            ?: return@withLock Result.failure(IllegalArgumentException("Model file path is missing."))
        val file = File(path)
        if (!file.exists() || file.length() < 1_000_000L) {
            return@withLock Result.failure(
                IllegalStateException("Model file is missing or incomplete (${file.length()} bytes): $path")
            )
        }

        if (engine != null && currentModelPath == path) {
            return@withLock Result.success(Unit)
        }

        val compat = inspectDeviceCompatibility(context, requiredRamMb = 1200)
        if (!compat.is64BitAbi) {
            return@withLock Result.failure(
                UnsupportedOperationException("LiteRT-LM requires a 64-bit ARM/x86_64 ABI; current device ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
            )
        }

        releaseLocked()

        return@withLock withContext(engineDispatcher) {
            try {
                val backend = when (config.backend) {
                    LlmBackendType.GPU -> Backend.GPU()
                    else -> Backend.CPU()
                }
                val engineConfig = EngineConfig(
                    modelPath = path,
                    backend = backend,
                    cacheDir = config.cacheDir ?: context.cacheDir.path
                )
                val createdEngine = Engine(engineConfig)
                createdEngine.initialize()
                // Only store after initialize() succeeds so close() is never called on failed init
                engine = createdEngine
                currentModelId = config.modelId
                currentModelPath = path
                Result.success(Unit)
            } catch (t: Throwable) {
                engine = null
                currentModelId = null
                currentModelPath = null
                Result.failure(
                    IllegalStateException(
                        "Failed to initialize LiteRT-LM (${config.backend.label}): ${t.message ?: t::class.simpleName}",
                        t
                    )
                )
            }
        }
    }

    override fun generateStream(
        systemPrompt: String,
        userPrompt: String,
        sampler: LlmSamplerConfig
    ): Flow<String> = callbackFlow {
        val job = launch(engineDispatcher) {
            val loadedEngine = engine
            if (loadedEngine == null) {
                close(IllegalStateException("No local LiteRT-LM model is currently loaded."))
                return@launch
            }
            var conversation: Conversation? = null
            isGenerating = true
            try {
                conversation = loadedEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemPrompt),
                        samplerConfig = SamplerConfig(
                            topK = sampler.topK,
                            topP = sampler.topP,
                            temperature = sampler.temperature.toDouble()
                        )
                    )
                )
                activeConversation = conversation
                conversation.sendMessageAsync(userPrompt).collect { message ->
                    trySend(message.toString())
                }
                close()
            } catch (e: CancellationException) {
                runCatching { conversation?.cancelProcess() }
                close(e)
            } catch (t: Throwable) {
                close(t)
            } finally {
                isGenerating = false
                activeConversation = null
                runCatching { conversation?.close() }
            }
        }

        awaitClose {
            if (job.isActive) {
                job.cancel()
            }
        }
    }

    override suspend fun cancelGeneration() {
        withContext(engineDispatcher) {
            runCatching { activeConversation?.cancelProcess() }
        }
    }

    override suspend fun release() {
        lifecycleMutex.withLock {
            releaseLocked()
        }
    }

    private suspend fun releaseLocked() {
        withContext(engineDispatcher) {
            var waitCycles = 0
            while (isGenerating && waitCycles < 30) {
                runCatching { activeConversation?.cancelProcess() }
                delay(100)
                waitCycles++
            }
            runCatching { activeConversation?.close() }
            activeConversation = null
            runCatching { engine?.close() }
            engine = null
            currentModelId = null
            currentModelPath = null
        }
    }

    fun shutdownExecutor() {
        executor.shutdown()
    }

    companion object {
        fun inspectDeviceCompatibility(context: Context, requiredRamMb: Int): DeviceCompatibilityReport {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalMb = memInfo.totalMem / (1024 * 1024)
            val availMb = memInfo.availMem / (1024 * 1024)
            val is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
            val hasOpenCl = listOf(
                "/vendor/lib64/libOpenCL.so",
                "/system/vendor/lib64/libOpenCL.so",
                "/system/lib64/libOpenCL.so"
            ).any { File(it).exists() }

            val warnings = mutableListOf<String>()
            if (!is64Bit) {
                warnings += "32-bit ABI detected; on-device LiteRT-LM requires 64-bit."
            }
            if (totalMb in 1 until requiredRamMb.toLong()) {
                warnings += "Device RAM (${totalMb} MB) is below recommended ${requiredRamMb} MB for this model."
            }
            if (!hasOpenCl) {
                warnings += "OpenCL library not detected in standard vendor paths; use CPU backend if GPU fails."
            }

            return DeviceCompatibilityReport(
                totalRamMb = totalMb,
                availableRamMb = availMb,
                is64BitAbi = is64Bit,
                hasOpenClLibrary = hasOpenCl,
                isCompatibleWithSelected = is64Bit && (totalMb == 0L || totalMb >= (requiredRamMb * 0.75).toLong()),
                warnings = warnings
            )
        }
    }
}
