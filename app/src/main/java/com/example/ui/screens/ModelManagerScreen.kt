package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.ActiveRuntimeState
import com.example.data.local.LocalModelEntity
import com.example.data.model.LlmBackendType
import com.example.data.model.ModelDownloadStatus
import com.example.ui.theme.Amber400
import com.example.ui.theme.Coral400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelManagerScreen(
    models: List<LocalModelEntity>,
    runtimeState: ActiveRuntimeState,
    defaultServerUrl: String,
    defaultServerModel: String,
    onBack: () -> Unit,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onImportModelFile: () -> Unit,
    onLoadModel: (String, LlmBackendType) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteWeights: (String) -> Unit,
    onConnectLocalServer: (String, String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Local AI Runtime & Models") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("models_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = onImportModelFile,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("import_litertlm_button")
                    ) {
                        Icon(Icons.Outlined.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Import .litertlm")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        ModelManagerContent(
            models = models,
            runtimeState = runtimeState,
            defaultServerUrl = defaultServerUrl,
            defaultServerModel = defaultServerModel,
            onDownloadModel = onDownloadModel,
            onCancelDownload = onCancelDownload,
            onImportModelFile = onImportModelFile,
            onLoadModel = onLoadModel,
            onUnloadModel = onUnloadModel,
            onDeleteWeights = onDeleteWeights,
            onConnectLocalServer = onConnectLocalServer,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        )
    }
}

@Composable
fun ModelManagerContent(
    models: List<LocalModelEntity>,
    runtimeState: ActiveRuntimeState,
    defaultServerUrl: String,
    defaultServerModel: String,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onImportModelFile: () -> Unit,
    onLoadModel: (String, LlmBackendType) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteWeights: (String) -> Unit,
    onConnectLocalServer: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedBackend by remember { mutableStateOf(LlmBackendType.CPU) }
    var serverUrl by remember { mutableStateOf(defaultServerUrl) }
    var serverModel by remember { mutableStateOf(defaultServerModel) }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(4.dp))
            RuntimeStatusCard(
                runtimeState = runtimeState,
                onUnload = onUnloadModel
            )
        }

        item {
            DeviceHardwareCard(runtimeState)
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("LiteRT-LM On-Device Models", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedBackend == LlmBackendType.CPU,
                        onClick = { selectedBackend = LlmBackendType.CPU },
                        label = { Text("CPU") }
                    )
                    FilterChip(
                        selected = selectedBackend == LlmBackendType.GPU,
                        onClick = { selectedBackend = LlmBackendType.GPU },
                        label = { Text("GPU") }
                    )
                }
            }
        }

        items(models, key = { it.id }) { model ->
            val isLoaded = runtimeState.isReady && runtimeState.loadedModelId == model.id
            val status = runCatching { ModelDownloadStatus.valueOf(model.status) }
                .getOrDefault(ModelDownloadStatus.NOT_DOWNLOADED)
            val progress = if (model.expectedSizeBytes > 0) {
                (model.downloadedBytes.toFloat() / model.expectedSizeBytes.toFloat()).coerceIn(0f, 1f)
            } else 0f

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (isLoaded) Emerald400 else MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${model.repoId} • ${model.quantization} • ${model.contextTokens} ctx",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (isLoaded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                if (isLoaded) "ACTIVE" else status.name,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isLoaded) Emerald400 else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        "Size: ${formatMb(model.expectedSizeBytes)} • Min RAM: ${model.minRamMb} MB • Offline after download • No API key",
                        style = MaterialTheme.typography.labelSmall,
                        color = Cyan400
                    )

                    if (status == ModelDownloadStatus.DOWNLOADING) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Downloading: ${formatMb(model.downloadedBytes)} / ${formatMb(model.expectedSizeBytes)} (${(progress * 100).toInt()}%)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    model.errorMessage?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = Coral400)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (status) {
                            ModelDownloadStatus.NOT_DOWNLOADED, ModelDownloadStatus.ERROR -> {
                                Button(
                                    onClick = { onDownloadModel(model.id) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("download_model_${model.id}")
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Download Weights")
                                }
                            }
                            ModelDownloadStatus.DOWNLOADING -> {
                                OutlinedButton(
                                    onClick = { onCancelDownload(model.id) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Cancel, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Cancel Download")
                                }
                            }
                            ModelDownloadStatus.READY, ModelDownloadStatus.INCOMPATIBLE -> {
                                if (isLoaded) {
                                    OutlinedButton(
                                        onClick = onUnloadModel,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Outlined.StopCircle, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Unload Model")
                                    }
                                } else {
                                    Button(
                                        onClick = { onLoadModel(model.id, selectedBackend) },
                                        enabled = !runtimeState.isLoading,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("load_model_${model.id}")
                                    ) {
                                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Load (${selectedBackend.name})")
                                    }
                                }
                                IconButton(onClick = { onDeleteWeights(model.id) }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete downloaded weights",
                                        tint = Coral400
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lan, contentDescription = null, tint = Cyan400)
                        Spacer(Modifier.width(8.dp))
                        Text("Optional Local LAN LLM Server", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Connect to Ollama or llama.cpp running on localhost/LAN (disabled by default; strictly local, no cloud APIs).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("Local Server URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = serverModel,
                        onValueChange = { serverModel = it },
                        label = { Text("Model Tag (e.g. qwen2.5-coder:7b)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onConnectLocalServer(serverUrl, serverModel) },
                            enabled = !runtimeState.isLoading,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("connect_local_server_button")
                        ) {
                            Text("Connect Local Server")
                        }
                        OutlinedButton(onClick = onImportModelFile) {
                            Text("Pick .litertlm")
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun RuntimeStatusCard(
    runtimeState: ActiveRuntimeState,
    onUnload: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (runtimeState.isReady) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (runtimeState.isReady) Emerald400 else MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (runtimeState.isReady) Icons.Outlined.CheckCircle else Icons.Outlined.Memory,
                    contentDescription = null,
                    tint = if (runtimeState.isReady) Emerald400 else Cyan400
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (runtimeState.isReady) "Runtime Ready: ${runtimeState.loadedModelName}"
                    else "Local LLM Runtime Idle",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                runtimeState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (runtimeState.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (runtimeState.isReady) {
                OutlinedButton(
                    onClick = onUnload,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Coral400)
                ) {
                    Text("Unload Runtime")
                }
            }
        }
    }
}

@Composable
private fun DeviceHardwareCard(runtimeState: ActiveRuntimeState) {
    val report = runtimeState.compatibilityReport ?: return
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Device Hardware Profile", style = MaterialTheme.typography.titleSmall)
            Text(
                "RAM: ${report.availableRamMb} MB free / ${report.totalRamMb} MB total • 64-bit ABI: ${if (report.is64BitAbi) "Yes" else "No"} • OpenCL GPU: ${if (report.hasOpenClLibrary) "Detected" else "CPU fallback"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            report.warnings.forEach { warn ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = Amber400)
                    Spacer(Modifier.width(6.dp))
                    Text(warn, style = MaterialTheme.typography.bodySmall, color = Amber400)
                }
            }
        }
    }
}

private fun formatMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0) else String.format("%.0f MB", mb)
}
