package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.example.data.local.ProjectFileEntity
import com.example.data.local.SnapshotEntity
import com.example.data.model.DiffLineType
import com.example.data.model.FileDiff
import com.example.ui.theme.Coral400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400
import com.example.ui.theme.TextMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExplorerVersionsPane(
    files: List<ProjectFileEntity>,
    selectedFilePath: String?,
    snapshots: List<SnapshotEntity>,
    onSelectFile: (String) -> Unit,
    onCreateFile: (String) -> Unit,
    onRenameFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onCreateSnapshot: (String, String) -> Unit,
    onInspectDiff: (SnapshotEntity) -> Unit,
    onRestoreSnapshot: (String) -> Unit,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableIntStateOf(0) } // 0 = Files, 1 = Versions
    var showNewFileDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var showNewSnapshotDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                    label = { Text("Files") }
                )
                FilterChip(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    leadingIcon = { Icon(Icons.Outlined.History, contentDescription = null) },
                    label = { Text("Versions") }
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        if (tab == 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${files.size} files", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(
                    onClick = { showNewFileDialog = true },
                    modifier = Modifier.testTag("new_file_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Create new file", tint = Cyan400)
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(files, key = { it.id }) { file ->
                    val isSelected = file.path == selectedFilePath
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        border = if (isSelected) BorderStroke(1.dp, Cyan400) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectFile(file.path) }
                            .testTag("file_item_${file.path}")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Description,
                                contentDescription = null,
                                tint = if (isSelected) Cyan400 else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                file.path,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            IconButton(onClick = { renameTarget = file.path }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename ${file.path}")
                            }
                            IconButton(onClick = { onDeleteFile(file.path) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${file.path}", tint = Coral400)
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${snapshots.size} snapshots", style = MaterialTheme.typography.labelMedium)
                OutlinedButton(
                    onClick = { showNewSnapshotDialog = true },
                    modifier = Modifier.testTag("create_snapshot_button")
                ) {
                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Save Version")
                }
            }
            val fmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(snapshots, key = { it.id }) { snap ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(snap.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                if (snap.isVerifiedWorking) {
                                    Icon(Icons.Outlined.Verified, contentDescription = "Verified build", tint = Emerald400)
                                }
                            }
                            Text(
                                "${fmt.format(Date(snap.createdAt))} • ${if (snap.isAutoSnapshot) "Auto" else "Manual"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                            if (snap.message.isNotBlank()) {
                                Text(snap.message, style = MaterialTheme.typography.bodySmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onInspectDiff(snap) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Difference, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Diff")
                                }
                                Button(
                                    onClick = { onRestoreSnapshot(snap.id) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Restore, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        TextButton(
            onClick = onOpenModels,
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            Text("Manage Local AI Models")
        }
    }

    if (showNewFileDialog) {
        var pathInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("New File") },
            text = {
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    label = { Text("Relative path (e.g. src/utils.js)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (pathInput.isNotBlank()) onCreateFile(pathInput)
                    showNewFileDialog = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") } }
        )
    }

    renameTarget?.let { oldPath ->
        var newPath by remember { mutableStateOf(oldPath) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename File") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("New relative path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameFile(oldPath, newPath)
                    renameTarget = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    if (showNewSnapshotDialog) {
        var nameInput by remember { mutableStateOf("Manual Checkpoint") }
        var msgInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewSnapshotDialog = false },
            title = { Text("Save Version Snapshot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Version Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = msgInput,
                        onValueChange = { msgInput = it },
                        label = { Text("Notes") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onCreateSnapshot(nameInput, msgInput)
                    showNewSnapshotDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showNewSnapshotDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun SnapshotDiffDialog(
    snapshot: SnapshotEntity,
    diffs: List<FileDiff>,
    onDismiss: () -> Unit,
    onRestore: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Diff vs '${snapshot.name}'") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (diffs.isEmpty()) {
                    item {
                        Text("Current workspace is identical to this snapshot.", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    items(diffs, key = { it.path }) { diff ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    "${diff.path} (${diff.changeType.name} +${diff.addedLines}/-${diff.removedLines})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Cyan400
                                )
                                diff.lines.filter { it.type != DiffLineType.CONTEXT }.take(40).forEach { line ->
                                    val prefix = if (line.type == DiffLineType.ADDED) "+" else "-"
                                    val color = if (line.type == DiffLineType.ADDED) Emerald400 else Coral400
                                    Text(
                                        "$prefix ${line.content}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = color
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onRestore) { Text("Restore This Version") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
