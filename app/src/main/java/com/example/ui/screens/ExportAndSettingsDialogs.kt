package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.FactorySettings
import com.example.data.local.ProjectEntity
import com.example.data.model.TechStack
import com.example.export.ExportResult
import com.example.export.ExportTarget
import com.example.ui.theme.Amber400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBottomSheet(
    project: ProjectEntity,
    lastExportResult: ExportResult?,
    onDismiss: () -> Unit,
    onSaveZip: (ExportTarget) -> Unit,
    onShareZip: (ExportTarget) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Export & Package", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        project.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close export sheet")
                }
            }

            if (lastExportResult != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Exported ${lastExportResult.fileName} (${lastExportResult.fileCount} files, ${lastExportResult.byteSize / 1024} KB)",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = Emerald400
                    )
                }
            }

            ExportTarget.entries.forEach { target ->
                val icon = when (target) {
                    ExportTarget.WEB_APP -> Icons.Outlined.Language
                    ExportTarget.PWA_OFFLINE -> Icons.Outlined.InstallMobile
                    ExportTarget.ANDROID_NATIVE -> Icons.Outlined.Android
                    ExportTarget.CAPACITOR_ANDROID -> Icons.Outlined.FolderZip
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = Cyan400)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(target.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    target.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            target.note,
                            style = MaterialTheme.typography.labelSmall,
                            color = Amber400
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSaveZip(target) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("export_save_${target.name.lowercase()}")
                            ) {
                                Text("Save ZIP")
                            }
                            OutlinedButton(
                                onClick = { onShareZip(target) },
                                modifier = Modifier.testTag("export_share_${target.name.lowercase()}")
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = "Share ZIP")
                                Spacer(Modifier.width(6.dp))
                                Text("Share")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProjectSettingsDialog(
    project: ProjectEntity,
    onDismiss: () -> Unit,
    onSave: (String, String, TechStack) -> Unit
) {
    var name by remember { mutableStateOf(project.name) }
    var description by remember { mutableStateOf(project.description) }
    var stack by remember {
        mutableStateOf(runCatching { TechStack.valueOf(project.techStack) }.getOrDefault(TechStack.HTML_JS))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Project Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Target Stack", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TechStack.entries.forEach { item ->
                        FilterChip(
                            selected = stack == item,
                            onClick = { stack = item },
                            label = { Text(item.badge) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, description, stack) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun GlobalFactorySettingsDialog(
    settings: FactorySettings,
    onDismiss: () -> Unit,
    onSaveRetries: (Int) -> Unit,
    onToggleTheme: (Boolean) -> Unit
) {
    var retries by remember { mutableIntStateOf(settings.maxRetryCount) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Factory Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dark Obsidian IDE Theme", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "High-contrast developer palette",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.darkTheme,
                        onCheckedChange = onToggleTheme
                    )
                }
                HorizontalDivider()
                Text(
                    "Autonomous Debugger Retry Limit: $retries",
                    style = MaterialTheme.typography.titleSmall
                )
                Slider(
                    value = retries.toFloat(),
                    onValueChange = { retries = it.toInt().coerceIn(1, 8) },
                    valueRange = 1f..8f,
                    steps = 6
                )
                Text(
                    "Maximum autonomous FIX -> REBUILD cycles before halting and reporting unresolved blockers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onSaveRetries(retries)
                onDismiss()
            }) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
