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
import java.util.Calendar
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

        val recent = db.chatDao().getRecent(4).reversed()
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", buildSystemPrompt()))

        for (m in recent) {
            val apiRole = if (m.role == "user") "user" else "assistant"
            val body = if (m.content.length > 500) m.content.take(500) + "..." else m.content
            messages.put(JSONObject().put("role", apiRole).put("content", body))
        }

        val tools = toolRegistry.getToolsSchemaForText(trimmed, includeAllTaskTools = false, forAutonomousExecution = false)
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
        val sys = "Idő: ${fmt.format(Date())}. KÖTELEZŐEN hívd meg a create_task eszközt a felhasználó feladatából! Konkrét hely/üzletközpont/cím (akár elgépeléssel) -> trigger_type=LOCATION_GEOFENCE, trigger_config={place_name, radius_meters, on_enter:true}. Általános helytípus -> NEARBY_POI. Időpont -> SCHEDULE_ONCE (trigger_at_iso: yyyy-MM-dd HH:mm) vagy SCHEDULE_DAILY (hour, minute). Értesítés -> NOTIFICATION. Wi-Fi -> WIFI_CONNECTED. Akku -> BATTERY_LEVEL. A description mezőbe az eredeti promptot írd, az action_prompt pedig pontosan őrizze meg a felhasználó összes kérését!"
        messages.put(JSONObject().put("role", "system").put("content", sys))
        messages.put(JSONObject().put("role", "user").put("content", clean))

        return try {
            val resp = client.chatCompletion(messages, toolRegistry.getCreateTaskOnlySchema(), temperature = 0.1)
            val call = resp.toolCalls.firstOrNull { it.name == "create_task" }
                ?: return false to "Nem sikerült felismerni a kiváltó feltételt. Próbáld pontosabban megfogalmazni."

            val argsObj = try { JSONObject(call.argumentsJson) } catch (_: Exception) { JSONObject() }
            if (argsObj.optString("description").isBlank()) {
                argsObj.put("description", clean)
            }
            val (ok, toolOut) = toolRegistry.execute("create_task", argsObj.toString())
            if (!ok) return false to toolOut

            val parsed = try { JSONObject(toolOut) } catch (_: Exception) { JSONObject() }
            if (parsed.optString("trigger_type") == TriggerTypes.LOCATION_GEOFENCE && !parsed.optBoolean("has_coordinates", true)) {
                return true to "Feladat elmentve, de a hely koordinátái nem találhatók — adj meg pontosabb helynevet."
            }
            true to "Aktív figyelés elindítva."
        } catch (e: Exception) {
            false to "Hiba a feladat mentésekor: ${e.message ?: "Hálózati hiba"}"
        }
    }

    suspend fun executeAutonomousTask(
        task: TaskEntity,
        triggerContext: String
    ): AgentRunResult {
        val cal = Calendar.getInstance()
        val weekOfYear = cal.get(Calendar.WEEK_OF_YEAR)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale("hu", "HU"))

        // Include previous outputs of this task so recurring/non-repeating requests (e.g. weekly recipes) never repeat
        val previousLogs = db.taskLogDao().getForTask(task.id).take(3)
        val historyContext = if (previousLogs.isNotEmpty()) {
            val prevFmt = SimpleDateFormat("yyyy-MM-dd", Locale("hu", "HU"))
            buildString {
                appendLine("\nKorábbi futások eredményei (kerüld az ismétlést):")
                previousLogs.forEach { l ->
                    appendLine("- ${prevFmt.format(Date(l.timestamp))}: ${l.responseText.take(350)}")
                }
            }
        } else ""

        val sysPrompt = buildString {
            append("Android Asszisztens háttérfeladat-végrehajtó vagy. ")
            append("Aktuális dátum és idő: ${fmt.format(cal.time)}, ${weekOfYear}. hét. ")
            append("Hajtsd végre TELJESEN, maradéktalanul és részletesen a felhasználó feladatát magyarul! ")
            append("A 'szólj' vagy 'értesíts' kizárólag a felhasználónak szóló helyi értesítést jelent — SOHA ne keress névjegyekben, ne indíts hívást és ne küldj SMS-t/emailt, hacsak a feladat kifejezetten nem kéri! ")
            append("A teljes válaszod automatikusan megjelenik értesítésben és a chatben is, ezért írd ki a teljes, kész eredményt. ")
            append("Ne használj emojikat és ne használj Markdown táblázatot — áttekinthető, tiszta felsorolást használj.")
        }

        val userPrompt = buildString {
            appendLine("Kiváltó esemény: $triggerContext")
            appendLine("Végrehajtandó feladat: ${task.actionPrompt}")
            if (historyContext.isNotBlank()) append(historyContext)
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", sysPrompt))
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))

        // Only pass data-reading tools (never create_task / send_notification!)
        val tools = toolRegistry.getToolsSchemaForText(task.actionPrompt, includeAllTaskTools = false, forAutonomousExecution = true)
        val result = runAgentLoop(messages, tools) {}
        val now = System.currentTimeMillis()

        // Store full response (up to 12,000 chars) so detailed lists are never truncated
        val fullText = result.replyText.take(12_000)
        db.taskDao().recordExecution(task.id, now, fullText)
        db.taskLogDao().insert(
            TaskLogEntity(
                taskId = task.id,
                taskTitle = task.title,
                triggerSummary = triggerContext,
                responseText = fullText,
                success = result.success,
                timestamp = now
            )
        )

        db.chatDao().insert(
            ChatMessageEntity(
                role = "task_event",
                content = "${task.title} — $triggerContext\n\n$fullText",
                toolCallsSummary = if (result.toolTraces.isNotEmpty()) gson.toJson(result.toolTraces) else null,
                timestamp = now
            )
        )

        if (task.notifyUser && fullText.isNotBlank()) {
            NotificationHelper.showInteractiveAlert(
                context = context,
                title = task.title,
                message = fullText,
                taskId = task.id,
                showIsland = true
            )
        }
        if (task.speakAloud && fullText.isNotBlank()) {
            ttsManager.speak("${task.title}. ${fullText.take(500)}")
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
                    finalReply = resp.content.trim()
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

            // Guarantee we never return empty/"Kész." — if empty after tool calls, ask once without tools for the full written answer
            if (finalReply.isBlank() || finalReply.equals("Kész.", ignoreCase = true) || finalReply.equals("Kész", ignoreCase = true)) {
                if (traces.isNotEmpty() || finalReply.isBlank()) {
                    messages.put(
                        JSONObject().put("role", "user").put(
                            "content",
                            "Írd le a teljes, részletes magyar választ a fenti kérésre! Ne használj emojikat."
                        )
                    )
                    val fallbackResp = client.chatCompletion(messages, tools = null)
                    if (fallbackResp.content.isNotBlank()) {
                        finalReply = fallbackResp.content.trim()
                    }
                }
            }

            if (finalReply.isBlank()) finalReply = "Elvégeztem a kért műveletet."
            AgentRunResult(replyText = finalReply, toolTraces = traces, success = true)
        } catch (e: Exception) {
            AgentRunResult(replyText = "Hiba: ${e.message ?: "Ismeretlen hiba"}", toolTraces = traces, success = false)
        }
    }

    private fun buildSystemPrompt(): String {
        val cal = Calendar.getInstance()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale("hu", "HU"))
        return "Személyes Android Asszisztens vagy. Magyarul, érthetően válaszolj, emojik nélkül. Idő: ${fmt.format(cal.time)} (${cal.get(Calendar.WEEK_OF_YEAR)}. hét). SOHA ne indíts hívást és ne küldj SMS-t/emailt kifejezett kérés nélkül. Feltételes/helyalapú/időzített kérésnél hívd a create_task eszközt."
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
