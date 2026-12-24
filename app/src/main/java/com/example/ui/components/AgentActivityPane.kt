package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.example.ai.OrchestratorState
import com.example.data.local.TaskItemEntity
import com.example.data.model.TaskStatus
import com.example.ui.theme.Amber400
import com.example.ui.theme.Coral400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400
import com.example.ui.theme.Violet400

@Composable
fun AgentActivityPane(
    orchestratorState: OrchestratorState,
    tasks: List<TaskItemEntity>,
    onSubmitPrompt: (String) -> Unit,
    onInterrupt: () -> Unit,
    onResumeWithInstruction: (String) -> Unit,
    onOpenModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    var subTab by remember { mutableIntStateOf(0) } // 0 = Activity, 1 = Plan & Tasks, 2 = Errors
    var promptInput by remember { mutableStateOf("") }

    Column(modifier = modifier.fillMaxSize()) {
        // Header + Phase Pill
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = Violet400)
                        Spacer(Modifier.width(6.dp))
                        Text(orchestratorState.activeAgent.displayName, style = MaterialTheme.typography.titleSmall)
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (orchestratorState.isRunning) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            orchestratorState.currentPhase,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cyan400
                        )
                    }
                }

                if (orchestratorState.isRunning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = subTab == 0,
                        onClick = { subTab = 0 },
                        label = { Text("Activity") }
                    )
                    FilterChip(
                        selected = subTab == 1,
                        onClick = { subTab = 1 },
                        label = { Text("Plan (${tasks.size})") }
                    )
                    FilterChip(
                        selected = subTab == 2,
                        onClick = { subTab = 2 },
                        label = { Text("Errors (${orchestratorState.diagnostics.size})") }
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        if (orchestratorState.requiresModelSetup || orchestratorState.blockerMessage != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, Coral400),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        orchestratorState.blockerMessage ?: "Local AI model setup required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Coral400
                    )
                    if (orchestratorState.requiresModelSetup) {
                        Button(onClick = onOpenModels) {
                            Text("Open Model Manager")
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (subTab) {
                0 -> {
                    if (orchestratorState.streamingTokenPreview.isNotBlank()) {
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, Violet400),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    orchestratorState.streamingTokenPreview,
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Cyan400
                                )
                            }
                        }
                    }
                    if (orchestratorState.activityLogs.isEmpty()) {
                        item {
                            Text(
                                "Submit a prompt below to start autonomous multi-agent execution (Planner → Developer → Package Manager → Build → Debugger → QA).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else {
                        items(orchestratorState.activityLogs.reversed(), key = { it.id }) { log ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(
                                    1.dp,
                                    if (log.isError) Coral400 else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            "${log.role.shortCode} • ${log.phase}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (log.isError) Coral400 else Cyan400
                                        )
                                    }
                                    Text(log.message, style = MaterialTheme.typography.bodySmall)
                                    log.detail?.let { det ->
                                        Text(
                                            det,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (orchestratorState.understanding.isNotBlank()) {
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Understanding", style = MaterialTheme.typography.labelMedium, color = Cyan400)
                                    Text(orchestratorState.understanding, style = MaterialTheme.typography.bodySmall)
                                    if (orchestratorState.planSummary.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text("Roadmap", style = MaterialTheme.typography.labelMedium, color = Violet400)
                                        Text(orchestratorState.planSummary, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                    items(tasks, key = { it.id }) { task ->
                        val status = runCatching { TaskStatus.valueOf(task.status) }.getOrDefault(TaskStatus.PENDING)
                        val (icon, tint) = when (status) {
                            TaskStatus.DONE -> Icons.Outlined.CheckCircle to Emerald400
                            TaskStatus.IN_PROGRESS -> Icons.Outlined.Sync to Cyan400
                            TaskStatus.FAILED -> Icons.Outlined.ErrorOutline to Coral400
                            TaskStatus.PENDING -> Icons.Outlined.RadioButtonUnchecked to Amber400
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(icon, contentDescription = status.name, tint = tint)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.titleSmall)
                                    if (task.description.isNotBlank()) {
                                        Text(
                                            task.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(task.assignedAgent, style = MaterialTheme.typography.labelSmall, color = Violet400)
                                }
                            }
                        }
                    }
                }
                else -> {
                    if (orchestratorState.diagnostics.isEmpty()) {
                        item {
                            Text(
                                "Zero build or runtime diagnostics.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Emerald400,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else {
                        items(orchestratorState.diagnostics, key = { it.id }) { diag ->
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, Coral400),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        "${diag.filePath ?: "workspace"}:${diag.line ?: 1} (${diag.source})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Coral400
                                    )
                                    Text(diag.message, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (orchestratorState.isRunning) {
                OutlinedButton(
                    onClick = onInterrupt,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("interrupt_agent_button")
                ) {
                    Icon(Icons.Outlined.PauseCircle, contentDescription = null, tint = Amber400)
                    Spacer(Modifier.width(6.dp))
                    Text("Interrupt Autonomous Loop")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    placeholder = {
                        Text(
                            if (orchestratorState.isPaused) "Add instructions & resume..."
                            else "Instruct AI agents..."
                        )
                    },
                    maxLines = 3,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("agent_instruction_input")
                )
                Spacer(Modifier.width(6.dp))
                IconButton(
                    enabled = promptInput.isNotBlank() && !orchestratorState.isRunning,
                    onClick = {
                        val text = promptInput.trim()
                        promptInput = ""
                        if (orchestratorState.isPaused) onResumeWithInstruction(text)
                        else onSubmitPrompt(text)
                    },
                    modifier = Modifier.testTag("agent_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send instruction", tint = Cyan400)
                }
            }
        }
    }
}
