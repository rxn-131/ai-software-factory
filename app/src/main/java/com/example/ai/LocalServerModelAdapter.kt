package com.example.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Optional local-workstation LLM adapter (Ollama / llama.cpp / OpenAI-compatible local server).
 * Disabled by default; never contacts external cloud endpoints.
 */
class LocalServerModelAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
) : LocalModelAdapter {

    override val adapterId: String = "local-server"
    override val displayName: String = "Local LAN LLM Server"

    private var baseUrl: String? = null
    private var modelName: String? = null
    @Volatile
    private var activeCall: Call? = null

    override val isLoaded: Boolean
        get() = !baseUrl.isNullOrBlank() && !modelName.isNullOrBlank()

    override val loadedModelId: String?
        get() = modelName

    override suspend fun load(config: ModelLoadConfig): Result<Unit> = withContext(Dispatchers.IO) {
        val url = config.serverUrl?.trim()?.trimEnd('/')
            ?: return@withContext Result.failure(IllegalArgumentException("Local server URL is required."))
        val model = config.serverModelName?.trim()
            ?: return@withContext Result.failure(IllegalArgumentException("Local model tag is required."))

        val host = runCatching { URI(url).host ?: "" }.getOrDefault("")
        val isLocalHost = host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2" ||
            host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")
        if (!isLocalHost) {
            return@withContext Result.failure(
                SecurityException("Only localhost or private LAN addresses are allowed for Local Server Adapter (got '$host').")
            )
        }

        return@withContext try {
            val probeReq = Request.Builder().url("$url/api/tags").get().build()
            httpClient.newCall(probeReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    // Also allow OpenAI-compatible /v1/models
                    val v1Req = Request.Builder().url("$url/v1/models").get().build()
                    httpClient.newCall(v1Req).execute().use { v1Resp ->
                        if (!v1Resp.isSuccessful) {
                            return@withContext Result.failure(
                                IllegalStateException("Local server returned HTTP ${resp.code}. Verify Ollama/llama.cpp is running at $url.")
                            )
                        }
                    }
                }
            }
            baseUrl = url
            modelName = model
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(IllegalStateException("Cannot reach local server at $url: ${t.message}", t))
        }
    }

    override fun generateStream(
        systemPrompt: String,
        userPrompt: String,
        sampler: LlmSamplerConfig
    ): Flow<String> = callbackFlow {
        val url = baseUrl
        val model = modelName
        if (url.isNullOrBlank() || model.isNullOrBlank()) {
            close(IllegalStateException("Local LAN server is not connected."))
            return@callbackFlow
        }

        val job = launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("model", model)
                    put("stream", true)
                    put(
                        "messages",
                        JSONArray().apply {
                            put(JSONObject().put("role", "system").put("content", systemPrompt))
                            put(JSONObject().put("role", "user").put("content", userPrompt))
                        }
                    )
                    put(
                        "options",
                        JSONObject().apply {
                            put("temperature", sampler.temperature)
                            put("top_k", sampler.topK)
                            put("top_p", sampler.topP)
                        }
                    )
                }

                val request = Request.Builder()
                    .url("$url/api/chat")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                val call = httpClient.newCall(request)
                activeCall = call
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        close(IllegalStateException("Local server error HTTP ${response.code}"))
                        return@launch
                    }
                    val body = response.body ?: run {
                        close(IllegalStateException("Empty response body from local server"))
                        return@launch
                    }
                    BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                        var line: String? = reader.readLine()
                        while (line != null) {
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty()) {
                                val json = runCatching { JSONObject(trimmed) }.getOrNull()
                                val chunk = json?.optJSONObject("message")?.optString("content")
                                    ?: json?.optString("response")
                                if (!chunk.isNullOrEmpty()) {
                                    trySend(chunk)
                                }
                                if (json?.optBoolean("done") == true) {
                                    break
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                }
                close()
            } catch (t: Throwable) {
                close(t)
            } finally {
                activeCall = null
            }
        }

        awaitClose {
            activeCall?.cancel()
            job.cancel()
        }
    }

    override suspend fun cancelGeneration() {
        activeCall?.cancel()
    }

    override suspend fun release() {
        activeCall?.cancel()
        baseUrl = null
        modelName = null
    }
}
