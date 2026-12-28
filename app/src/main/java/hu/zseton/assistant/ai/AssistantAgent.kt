package hu.zseton.assistant.ai

import android.content.Context
import com.google.gson.Gson
import hu.zseton.assistant.data.AppDatabase
import hu.zseton.assistant.data.ChatMessageEntity
import hu.zseton.assistant.data.SettingsStore
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TaskLogEntity
import hu.zseton.assistant.data.ToolTrace
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.service.AssistantMonitorService
import hu.zseton.assistant.tools.NotificationHelper
import hu.zseton.assistant.tools.ToolRegistry
import hu.zseton.assistant.tools.TtsManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AgentRunResult(
    val replyText: String,
    val toolTraces: List<ToolTrace>,
    val success: Boolean
)

class AssistantAgent(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    private val client: AssistantAiClient,
    private val toolRegistry: ToolRegistry,
    private val ttsManager: TtsManager
) {
    private val gson = Gson()

    suspend fun handleUserMessage(
        userText: String,
        onStatus: (String) -> Unit = {}
    ): AgentRunResult {
        val trimmed = userText.trim()
        db.chatDao().insert(
            ChatMessageEntity(
                role = "user",
                content = trimmed,
                timestamp = System.currentTimeMillis()
            )
        )

        // Only send the last 4 messages (2 recent exchanges) + compact system prompt -> low token usage
        val recent = db.chatDao().getRecent(4).reversed()
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", buildSystemPrompt()))

        for (m in recent) {
            val apiRole = if (m.role == "user") "user" else "assistant"
            val body = if (m.content.length > 500) m.content.take(500) + "..." else m.content
            messages.put(JSONObject().put("role", apiRole).put("content", body))
        }

        val tools = toolRegistry.getToolsSchemaForText(trimmed, includeAllTaskTools = false)
        val result = runAgentLoop(messages, tools, onStatus)

        db.chatDao().insert(
            ChatMessageEntity(
                role = "assistant",
                content = result.replyText,
                toolCallsSummary = if (result.toolTraces.isNotEmpty()) gson.toJson(result.toolTraces) else null,
                timestamp = System.currentTimeMillis()
            )
        )

        if (settingsStore.current().ttsEnabled && result.success && result.replyText.isNotBlank()) {
            ttsManager.speak(result.replyText)
        }

        return result
    }

    suspend fun createTaskFromPrompt(prompt: String): Pair<Boolean, String> {
        val clean = prompt.trim()
        if (clean.isBlank()) return false to "Írj be egy feladatot."

        val messages = JSONArray()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("hu", "HU"))
        val sys = "Idő: ${fmt.format(Date())}. Hívd meg a create_task eszközt egyszer a felhasználó promptja alapján. Konkrét hely/cím -> LOCATION_GEOFENCE (place_name, radius_meters, on_enter=true). Helytípus -> NEARBY_POI. Időpont -> SCHEDULE_DAILY/INTERVAL/ONCE. Értesítés -> NOTIFICATION. Wi-Fi -> WIFI_CONNECTED. Akku -> BATTERY_LEVEL."
        messages.put(JSONObject().put("role", "system").put("content", sys))
        messages.put(JSONObject().put("role", "user").put("content", clean))

        val tools = toolRegistry.getToolsSchemaForText(clean, includeAllTaskTools = true)
        val result = runAgentLoop(messages, tools) {}
        val created = result.toolTraces.any { it.toolName == "create_task" && it.success }
        if (!created) {
            db.taskDao().insert(
                TaskEntity(
                    title = clean.take(48),
                    description = clean,
                    enabled = true,
                    triggerType = TriggerTypes.MANUAL,
                    triggerConfigJson = "{}",
                    actionPrompt = clean
                )
            )
            AssistantMonitorService.syncWithTasks(context)
        }
        return true to "Feladat elmentve és aktiválva."
    }

    suspend fun executeAutonomousTask(
        task: TaskEntity,
        triggerContext: String
    ): AgentRunResult {
        val messages = JSONArray()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("hu", "HU"))
        messages.put(
            JSONObject().put(
                "role",
                "system"
            ).put("content", "Android Asszisztens háttérfeladat. Idő: ${fmt.format(Date())}. Végezd el a feladatot és írj rövid magyar választ.")
        )
        messages.put(
            JSONObject().put("role", "user").put(
                "content",
                "Esemény: $triggerContext\nFeladat: ${task.actionPrompt}"
            )
        )

        val tools = toolRegistry.getToolsSchemaForText("${task.actionPrompt} $triggerContext", includeAllTaskTools = false)
        val result = runAgentLoop(messages, tools) {}
        val now = System.currentTimeMillis()

        db.taskDao().recordExecution(task.id, now, result.replyText.take(400))
        db.taskLogDao().insert(
            TaskLogEntity(
                taskId = task.id,
                taskTitle = task.title,
                triggerSummary = triggerContext,
                responseText = result.replyText,
                success = result.success,
                timestamp = now
            )
        )

        db.chatDao().insert(
            ChatMessageEntity(
                role = "task_event",
                content = "${task.title} — $triggerContext\n\n${result.replyText}",
                toolCallsSummary = if (result.toolTraces.isNotEmpty()) gson.toJson(result.toolTraces) else null,
                timestamp = now
            )
        )

        if (task.notifyUser && result.replyText.isNotBlank()) {
            NotificationHelper.showInteractiveAlert(
                context = context,
                title = task.title,
                message = result.replyText,
                taskId = task.id,
                showIsland = true
            )
        }
        if (task.speakAloud && result.replyText.isNotBlank()) {
            ttsManager.speak("${task.title}. ${result.replyText}")
        }

        return result
    }

    private suspend fun runAgentLoop(
        messages: JSONArray,
        tools: JSONArray,
        onStatus: (String) -> Unit
    ): AgentRunResult {
        val traces = mutableListOf<ToolTrace>()

        return try {
            var finalReply = ""
            val activeTools = if (tools.length() > 0) tools else null
            for (step in 1..6) {
                onStatus(if (step == 1) "Gondolkodom..." else "Feldolgozás...")
                val resp = client.chatCompletion(messages, activeTools)

                if (resp.toolCalls.isEmpty()) {
                    finalReply = resp.content.ifBlank { "Kész." }
                    break
                }

                val assistantMsg = JSONObject().apply {
                    put("role", "assistant")
                    if (resp.content.isBlank()) put("content", JSONObject.NULL) else put("content", resp.content)
                    val tcArr = JSONArray()
                    for (tc in resp.toolCalls) {
                        tcArr.put(JSONObject().apply {
                            put("id", tc.id)
                            put("type", "function")
                            put("function", JSONObject().apply {
                                put("name", tc.name)
                                put("arguments", tc.argumentsJson)
                            })
                        })
                    }
                    put("tool_calls", tcArr)
                }
                messages.put(assistantMsg)

                for (tc in resp.toolCalls) {
                    onStatus(localizeToolName(tc.name))
                    val (ok, toolResult) = toolRegistry.execute(tc.name, tc.argumentsJson)
                    traces.add(
                        ToolTrace(
                            toolName = tc.name,
                            argumentsSummary = tc.argumentsJson.take(120),
                            resultSummary = toolResult.take(180),
                            success = ok
                        )
                    )
                    messages.put(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", tc.id)
                        put("content", toolResult.take(2500))
                    })
                }
            }

            if (finalReply.isBlank()) finalReply = "Kész."
            AgentRunResult(replyText = finalReply, toolTraces = traces, success = true)
        } catch (e: Exception) {
            AgentRunResult(replyText = "Hiba: ${e.message ?: "Ismeretlen hiba"}", toolTraces = traces, success = false)
        }
    }

    private fun buildSystemPrompt(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale("hu", "HU"))
        return "Személyes Android Asszisztens vagy. Válaszolj röviden, magyarul. Idő: ${fmt.format(Date())}. Feltételes/helyalapú/időzített kérésnél hívd a create_task eszközt."
    }

    companion object {
        fun localizeToolName(name: String): String = when (name) {
            "create_task" -> "Feladat létrehozása"
            "list_tasks" -> "Feladatok"
            "toggle_task" -> "Feladat módosítása"
            "delete_task" -> "Feladat törlése"
            "search_phone_notes" -> "Jegyzetek olvasása"
            "open_phone_notes_app" -> "Jegyzetek megnyitása"
            "gmail_search" -> "Gmail keresés"
            "gmail_read" -> "Levél olvasása"
            "gmail_send" -> "Email küldése"
            "google_calendar_list" -> "Naptár"
            "google_calendar_create" -> "Naptáresemény"
            "google_drive_search" -> "Drive keresés"
            "google_sheets_read" -> "Sheets olvasás"
            "google_sheets_append" -> "Sheets írás"
            "google_tasks_list" -> "Google Tasks"
            "google_tasks_create" -> "Új Google Task"
            "get_current_location" -> "Helyzet"
            "search_nearby_places" -> "Közeli helyek"
            "save_named_place" -> "Hely mentése"
            "get_weather" -> "Időjárás"
            "get_device_status" -> "Eszközállapot"
            "toggle_flashlight" -> "Zseblámpa"
            "set_volume" -> "Hangerő"
            "set_ringer_mode" -> "Csengési mód"
            "set_brightness" -> "Fényerő"
            "search_contacts" -> "Névjegyek"
            "make_phone_call" -> "Hívás"
            "send_sms" -> "SMS"
            "set_alarm" -> "Ébresztő"
            "set_timer" -> "Időzítő"
            "launch_app" -> "Alkalmazás"
            "send_notification" -> "Értesítés"
            "get_recent_notifications" -> "Értesítések"
            "get_screen_text" -> "Képernyő"
            "web_search" -> "Keresés"
            else -> name
        }
    }
}
