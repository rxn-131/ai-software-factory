package com.example.ai

import com.example.data.model.LlmBackendType
import kotlinx.coroutines.flow.Flow

data class LlmSamplerConfig(
    val topK: Int = 20,
    val topP: Double = 0.92,
    val temperature: Double = 0.25
)

data class ModelLoadConfig(
    val modelId: String,
    val modelName: String,
    val modelPath: String? = null,
    val backend: LlmBackendType = LlmBackendType.CPU,
    val cacheDir: String? = null,
    val serverUrl: String? = null,
    val serverModelName: String? = null
)

data class DeviceCompatibilityReport(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val is64BitAbi: Boolean,
    val hasOpenClLibrary: Boolean,
    val isCompatibleWithSelected: Boolean,
    val warnings: List<String>
)

interface LocalModelAdapter {
    val adapterId: String
    val displayName: String
    val isLoaded: Boolean
    val loadedModelId: String?

    suspend fun load(config: ModelLoadConfig): Result<Unit>

    fun generateStream(
        systemPrompt: String,
        userPrompt: String,
        sampler: LlmSamplerConfig = LlmSamplerConfig()
    ): Flow<String>

    suspend fun cancelGeneration()

    suspend fun release()
}
