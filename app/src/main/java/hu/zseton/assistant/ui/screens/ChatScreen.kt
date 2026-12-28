package hu.zseton.assistant.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import hu.zseton.assistant.ai.AssistantAgent
import hu.zseton.assistant.data.ChatMessageEntity
import hu.zseton.assistant.data.ToolTrace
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
fun ChatScreen(
    viewModel: MainViewModel,
    isListeningVoice: Boolean,
    onStartVoiceInput: () -> Unit
) {
    val messages by viewModel.messages.collectAsState()
    val isThinking by viewModel.isThinking.collectAsState()
    val statusText by viewModel.statusText.collectAsState()
    val settings by viewModel.settings.collectAsState()

    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, isThinking) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Minimal Clean Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgDark)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Asszisztens",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                val next = !settings.ttsEnabled
                viewModel.updateSettings { it.copy(ttsEnabled = next) }
                if (!next) viewModel.stopSpeaking()
                viewModel.showMessage(if (next) "Felolvasás bekapcsolva" else "Felolvasás kikapcsolva")
            }) {
                Icon(
                    imageVector = if (settings.ttsEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                    contentDescription = "Felolvasás",
                    tint = if (settings.ttsEnabled) TextPrimary else TextSecondary
                )
            }
            if (messages.isNotEmpty()) {
                IconButton(onClick = { viewModel.clearChatHistory() }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Törlés",
                        tint = TextSecondary
                    )
                }
            }
        }
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

        // Messages or Clean Empty State
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Miben segíthetek?",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Kérdezz bármit, vagy adj meg egy háttérben figyelt feladatot.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(24.dp))

                    val examples = listOf(
                        "Ha a Pólus közelében vagyok, küldj egy értesítést",
                        "Mi van ma a naptáramban és a Gmailben?",
                        "Nézd meg a jegyzeteimet a telefonon"
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        examples.forEach { prompt ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = SurfaceDark,
                                border = BorderStroke(1.dp, BorderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.sendChatMessage(prompt) }
                            ) {
                                Text(
                                    text = prompt,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageItem(msg = msg)
                    }
                }
            }
        }

        // Subtle live status bar
        AnimatedVisibility(visible = isThinking || isListeningVoice) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isListeningVoice) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(StatusRose)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Hallgatlak...", color = TextPrimary, style = MaterialTheme.typography.bodySmall)
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = TextPrimary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = statusText.ifBlank { "Gondolkodom..." },
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // Clean Composer
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgDark)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onStartVoiceInput,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (isListeningVoice) StatusRose.copy(alpha = 0.2f) else SurfaceDark)
            ) {
                Icon(
                    imageVector = if (isListeningVoice) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    contentDescription = "Hangbevitel",
                    tint = if (isListeningVoice) StatusRose else TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("Üzenet...", color = TextSecondary) },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TextSecondary,
                    unfocusedBorderColor = BorderSubtle,
                    focusedContainerColor = SurfaceDark,
                    unfocusedContainerColor = SurfaceDark,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    if (inputText.isNotBlank() && !isThinking) {
                        viewModel.sendChatMessage(inputText)
                        inputText = ""
                    }
                },
                enabled = inputText.isNotBlank() && !isThinking,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (inputText.isNotBlank() && !isThinking) AccentPrimary else SurfaceDark)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Küldés",
                    tint = if (inputText.isNotBlank() && !isThinking) BgDark else TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageItem(msg: ChatMessageEntity) {
    val isUser = msg.role == "user"
    val isTaskEvent = msg.role == "task_event"
    val timeText = remember(msg.timestamp) {
        SimpleDateFormat("HH:mm", Locale("hu", "HU")).format(Date(msg.timestamp))
    }

    val traces: List<ToolTrace> = remember(msg.toolCallsSummary) {
        if (msg.toolCallsSummary.isNullOrBlank()) emptyList()
        else try {
            val type = object : TypeToken<List<ToolTrace>>() {}.type
            Gson().fromJson(msg.toolCallsSummary, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = when {
                isUser -> SurfaceElevated
                else -> SurfaceDark
            },
            border = BorderStroke(
                1.dp,
                if (isTaskEvent) StatusGreen.copy(alpha = 0.45f) else BorderSubtle
            ),
            modifier = Modifier.widthIn(max = 315.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                if (isTaskEvent) {
                    Text(
                        text = "Automatikus feladat",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusGreen,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(4.dp))
                }

                if (traces.isNotEmpty()) {
                    Text(
                        text = traces.joinToString(" · ") { AssistantAgent.localizeToolName(it.toolName) },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = if (expanded) 6 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clickable { expanded = !expanded }
                            .padding(bottom = 6.dp)
                    )
                }

                Text(
                    text = msg.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    lineHeight = 21.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}
