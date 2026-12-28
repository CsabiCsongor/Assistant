package hu.zseton.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.service.TaskTriggerEvaluator
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.theme.AccentCoral
import hu.zseton.assistant.ui.theme.BgDark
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
    var viewingResultTask by remember { mutableStateOf<TaskEntity?>(null) }

    val activeCount = tasks.count { it.enabled && it.triggerType != hu.zseton.assistant.data.TriggerTypes.MANUAL }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Feladatok",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (monitorStatus.running) StatusGreen else TextSecondary)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (activeCount > 0) "$activeCount aktív figyelés" else "Nincs aktív figyelés",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = SurfaceDark,
                modifier = Modifier.size(40.dp)
            ) {
                IconButton(onClick = { showLogsDialog = true }) {
                    Icon(Icons.Rounded.History, contentDescription = "Napló", tint = TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Prompt Creator Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = SurfaceDark,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = promptInput,
                            onValueChange = { promptInput = it },
                            placeholder = {
                                Text(
                                    "Írd be, mit figyeljen és mit csináljon...",
                                    color = TextSecondary
                                )
                            },
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentCoral.copy(alpha = 0.7f),
                                unfocusedBorderColor = Color.Transparent,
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
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentCoral,
                                contentColor = Color(0xFF140A05)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            if (isCreating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF140A05)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Mentés...", fontWeight = FontWeight.SemiBold)
                            } else {
                                Text("Hozzáadás", fontWeight = FontWeight.Bold)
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
                            .padding(vertical = 36.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Még nincs aktív feladatod. Írj be egy feltételt fent, és automatikusan figyelem a háttérben.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            }

            items(tasks, key = { it.id }) { task ->
                TaskCardItem(
                    task = task,
                    onToggle = { viewModel.toggleTask(task, it) },
                    onDelete = { viewModel.deleteTask(task) },
                    onOpenResult = { viewingResultTask = task }
                )
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (viewingResultTask != null) {
        val t = viewingResultTask!!
        AlertDialog(
            onDismissRequest = { viewingResultTask = null },
            containerColor = SurfaceDark,
            title = { Text(t.title, color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = t.lastResult ?: "Még nincs eredmény.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        lineHeight = 22.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingResultTask = null }) {
                    Text("Bezárás", color = AccentCoral, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            containerColor = SurfaceDark,
            title = { Text("Futási napló", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                if (logs.isEmpty()) {
                    Text("Még nem futott le automatikus feladat.", color = TextSecondary)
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
                                shape = RoundedCornerShape(14.dp),
                                color = SurfaceElevated,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "${log.taskTitle} · ${fmt.format(Date(log.timestamp))}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = AccentCoral,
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
private fun TaskCardItem(
    task: TaskEntity,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onOpenResult: () -> Unit
) {
    val triggerSummary = remember(task.triggerType, task.triggerConfigJson) {
        TaskTriggerEvaluator.describeTriggerHu(task)
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = SurfaceDark,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (task.enabled) StatusGreen else TextSecondary.copy(alpha = 0.4f))
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (task.enabled) TextPrimary else TextSecondary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = triggerSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.enabled) AccentCoral else TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = task.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF140A05),
                        checkedTrackColor = AccentCoral,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SurfaceElevated
                    )
                )
            }

            val promptText = task.description.ifBlank { task.actionPrompt }
            if (promptText.isNotBlank() && promptText != task.title) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = promptText,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 19.sp
                )
            }

            if (!task.lastResult.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                val lastTime = task.lastTriggeredAt?.let {
                    SimpleDateFormat("MM.dd HH:mm", Locale("hu", "HU")).format(Date(it))
                } ?: ""
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = BgDark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenResult() }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Utolsó értesítés ($lastTime)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Text("Teljes megnyitása", style = MaterialTheme.typography.labelSmall, color = AccentCoral, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(task.lastResult, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 4)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Törlés",
                        tint = TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}
