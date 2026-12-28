package hu.zseton.assistant.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.service.TaskTriggerEvaluator
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.theme.AccentPrimary
import hu.zseton.assistant.ui.theme.BgDark
import hu.zseton.assistant.ui.theme.BorderSubtle
import hu.zseton.assistant.ui.theme.StatusGreen
import hu.zseton.assistant.ui.theme.StatusRose
import hu.zseton.assistant.ui.theme.SurfaceDark
import hu.zseton.assistant.ui.theme.SurfaceElevated
import hu.zseton.assistant.ui.theme.TextPrimary
import hu.zseton.assistant.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TasksScreen(viewModel: MainViewModel) {
    val tasks by viewModel.tasks.collectAsState()
    val logs by viewModel.taskLogs.collectAsState()
    val monitorStatus by viewModel.monitorStatus.collectAsState()
    val isCreating by viewModel.isCreatingTask.collectAsState()

    var promptInput by remember { mutableStateOf("") }
    var showLogsDialog by remember { mutableStateOf(false) }

    val activeCount = tasks.count { it.enabled }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Minimal Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Feladatok",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (monitorStatus.running) StatusGreen else TextSecondary)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (activeCount > 0) "$activeCount aktív figyelés" else "Nincs aktív figyelés",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            IconButton(onClick = { showLogsDialog = true }) {
                Icon(Icons.Rounded.History, contentDescription = "Napló", tint = TextSecondary)
            }
        }
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Simple Prompt-Only Task Creator
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SurfaceDark,
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Új feladat prompt",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextPrimary
                        )
                        OutlinedTextField(
                            value = promptInput,
                            onValueChange = { promptInput = it },
                            placeholder = {
                                Text(
                                    "Pl.: Ha a Pólus közelében vagyok, küldjön egy értesítést",
                                    color = TextSecondary
                                )
                            },
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = TextSecondary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedContainerColor = BgDark,
                                unfocusedContainerColor = BgDark,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                if (promptInput.isNotBlank()) {
                                    viewModel.addTaskFromPrompt(promptInput)
                                    promptInput = ""
                                }
                            },
                            enabled = promptInput.isNotBlank() && !isCreating,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentPrimary,
                                contentColor = BgDark
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isCreating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = BgDark
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Feldolgozás...")
                            } else {
                                Text("Feladat hozzáadása", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (tasks.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Írj be fent egy promptot — az Asszisztens automatikusan beállítja és figyeli.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            }

            items(tasks, key = { it.id }) { task ->
                CleanTaskCard(
                    task = task,
                    onToggle = { viewModel.toggleTask(task, it) },
                    onRunNow = { viewModel.runTaskNow(task) },
                    onDelete = { viewModel.deleteTask(task) }
                )
            }
        }
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            containerColor = SurfaceDark,
            title = { Text("Futási napló", color = TextPrimary) },
            text = {
                if (logs.isEmpty()) {
                    Text("Még nem futott le feladat.", color = TextSecondary)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val fmt = SimpleDateFormat("MM.dd HH:mm", Locale("hu", "HU"))
                        logs.take(20).forEach { log ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SurfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = "${log.taskTitle} · ${fmt.format(Date(log.timestamp))}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(log.triggerSummary, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                    Spacer(Modifier.height(4.dp))
                                    Text(log.responseText.take(240), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLogsDialog = false }) { Text("Bezárás", color = TextPrimary) }
            },
            dismissButton = {
                if (logs.isNotEmpty()) {
                    TextButton(onClick = { viewModel.clearTaskLogs() }) { Text("Törlés", color = StatusRose) }
                }
            }
        )
    }
}

@Composable
private fun CleanTaskCard(
    task: TaskEntity,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit
) {
    val triggerSummary = remember(task.triggerType, task.triggerConfigJson) {
        TaskTriggerEvaluator.describeTriggerHu(task)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceDark,
        border = BorderStroke(
            1.dp,
            if (task.enabled) StatusGreen.copy(alpha = 0.45f) else BorderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (task.enabled) TextPrimary else TextSecondary
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = triggerSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.enabled) StatusGreen else TextSecondary
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = task.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = BgDark,
                        checkedTrackColor = StatusGreen,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceElevated
                    )
                )
            }

            val promptText = task.description.ifBlank { task.actionPrompt }
            if (promptText.isNotBlank() && promptText != task.title) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = promptText,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            if (!task.lastResult.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                val lastTime = task.lastTriggeredAt?.let {
                    SimpleDateFormat("MM.dd HH:mm", Locale("hu", "HU")).format(Date(it))
                } ?: ""
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = BgDark,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Utolsó futás ($lastTime)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Spacer(Modifier.height(2.dp))
                        Text(task.lastResult, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 3)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onRunNow,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderSubtle),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Futtatás", color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Törlés", tint = TextSecondary)
                }
            }
        }
    }
}
