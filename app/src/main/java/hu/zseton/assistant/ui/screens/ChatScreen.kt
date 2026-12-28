package hu.zseton.assistant.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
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
import hu.zseton.assistant.ui.theme.AccentCoral
import hu.zseton.assistant.ui.theme.AccentCoralSoft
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
fun ChatScreen(
    viewModel: MainViewModel,
    isListeningVoice: Boolean,
    onStartVoiceInput: () -> Unit,
    onTakeChatPhoto: (caption: String) -> Unit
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
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Asszisztens",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = TextPrimary
                )
            }
            Surface(
                shape = CircleShape,
                color = if (settings.ttsEnabled) AccentCoralSoft else SurfaceDark,
                modifier = Modifier.size(40.dp)
            ) {
                IconButton(onClick = {
                    val next = !settings.ttsEnabled
                    viewModel.updateSettings { it.copy(ttsEnabled = next) }
                    if (!next) viewModel.stopSpeaking()
                    viewModel.showMessage(if (next) "Felolvasás bekapcsolva" else "Felolvasás kikapcsolva")
                }) {
                    Icon(
                        imageVector = if (settings.ttsEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                        contentDescription = "Felolvasás",
                        tint = if (settings.ttsEnabled) AccentCoral else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (messages.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = SurfaceDark,
                    modifier = Modifier.size(40.dp)
                ) {
                    IconButton(onClick = { viewModel.clearChatHistory() }) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Törlés",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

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
                        .padding(horizontal = 26.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(AccentCoral)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Miben segíthetek?",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.6).sp,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Írj vagy beszélj — kezelem a telefonodat, a naptáradat, a jegyzeteidet és a háttérfeladataidat.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        lineHeight = 22.sp
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageItem(msg = msg)
                    }
                }
            }
        }

        // Subtle live status pill
        AnimatedVisibility(visible = isThinking || isListeningVoice) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isListeningVoice) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(AccentCoral)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Hallgatlak...", color = AccentCoral, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = AccentCoral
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

        // Tactile Floating Composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = if (isListeningVoice) AccentCoral else SurfaceDark,
                modifier = Modifier.size(44.dp)
            ) {
                IconButton(onClick = onStartVoiceInput) {
                    Icon(
                        imageVector = if (isListeningVoice) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = "Hangbevitel",
                        tint = if (isListeningVoice) Color(0xFF140A05) else TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = CircleShape,
                color = SurfaceDark,
                modifier = Modifier.size(44.dp)
            ) {
                IconButton(onClick = {
                    val caption = inputText.trim()
                    inputText = ""
                    onTakeChatPhoto(caption)
                }) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = "Fotó",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("Üzenet...", color = TextSecondary) },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCoral.copy(alpha = 0.7f),
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = SurfaceDark,
                    unfocusedContainerColor = SurfaceDark,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )
            Spacer(Modifier.width(10.dp))
            Surface(
                shape = CircleShape,
                color = if (inputText.isNotBlank() && !isThinking) AccentCoral else SurfaceDark,
                modifier = Modifier.size(48.dp)
            ) {
                IconButton(
                    onClick = {
                        if (inputText.isNotBlank() && !isThinking) {
                            viewModel.sendChatMessage(inputText)
                            inputText = ""
                        }
                    },
                    enabled = inputText.isNotBlank() && !isThinking
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Küldés",
                        tint = if (inputText.isNotBlank() && !isThinking) Color(0xFF140A05) else TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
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
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            color = when {
                isUser -> AccentCoralSoft
                else -> SurfaceDark
            },
            modifier = Modifier.widthIn(max = 315.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (isTaskEvent) {
                    Text(
                        text = "AUTOMATIKUS FELADAT",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusGreen,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                    Spacer(Modifier.height(4.dp))
                }

                if (traces.isNotEmpty()) {
                    Text(
                        text = traces.joinToString(" · ") { AssistantAgent.localizeToolName(it.toolName) },
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCoral,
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
                    lineHeight = 22.sp
                )
                Spacer(Modifier.height(5.dp))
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
