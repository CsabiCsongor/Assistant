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

        // Keep only the last 6 messages (3 recent exchanges) so context stays fast & focused
        val recent = db.chatDao().getRecent(6).reversed()
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", buildSystemPrompt()))

        for (m in recent) {
            val apiRole = if (m.role == "user") "user" else "assistant"
            messages.put(JSONObject().put("role", apiRole).put("content", m.content))
        }

        val result = runAgentLoop(messages, onStatus)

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

    /**
     * Converts a single natural-language user prompt (e.g. "Ha a Pólus közelében vagyok küldjön értesítést")
     * into an active monitored TaskEntity via the AI tool parser.
     */
    suspend fun createTaskFromPrompt(prompt: String): Pair<Boolean, String> {
        val clean = prompt.trim()
        if (clean.isBlank()) return false to "Írj be egy feladat promptot."

        val messages = JSONArray()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale("hu", "HU"))
        val sys = """
            Te az Asszisztens feladat-feldolgozója vagy. Aktuális idő: ${fmt.format(Date())}.
            A felhasználó beírt egy természetes nyelvű feladat promptot.
            KÖTELEZŐEN hívd meg a `create_task` eszközt pontosan egyszer a prompt alapján!
            - Ha konkrét helyet/bevásárlóközpontot/címet említ (pl. "Pólus", "Pólus Center", "Westend", "Otthon", "Munkahely"): trigger_type="LOCATION_GEOFENCE", trigger_config={"place_name":"Pólus Center, Budapest","radius_meters":350,"on_enter":true}.
            - Ha általános helytípust említ (pl. "kisbolt", "gyógyszertár", "benzinkút"): trigger_type="NEARBY_POI", trigger_config={"poi_category":"...","radius_meters":250}.
            - Ha napi időpontot említ (pl. "minden reggel 8-kor"): trigger_type="SCHEDULE_DAILY", trigger_config={"hour":8,"minute":0}.
            - Ha értesítést említ: trigger_type="NOTIFICATION".
            - Ha Wi-Fi-t említ: trigger_type="WIFI_CONNECTED".
            - Ha akkumulátort említ: trigger_type="BATTERY_LEVEL".
            - A `description` mezőbe írd az eredeti promptot, az `action_prompt` mezőbe pedig a végrehajtandó utasítást.
        """.trimIndent()
        messages.put(JSONObject().put("role", "system").put("content", sys))
        messages.put(JSONObject().put("role", "user").put("content", clean))

        val result = runAgentLoop(messages) {}
        val created = result.toolTraces.any { it.toolName == "create_task" && it.success }
        if (!created) {
            // Offline/fallback: still save the prompt so the user never loses it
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
            return true to "Feladat elmentve."
        }
        return true to "Feladat létrehozva és aktiválva."
    }

    suspend fun executeAutonomousTask(
        task: TaskEntity,
        triggerContext: String,
        manualTest: Boolean = false
    ): AgentRunResult {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", buildAutonomousSystemPrompt()))
        val userPrompt = buildString {
            appendLine("AUTOMATIKUS FELADAT")
            appendLine("Feladat: ${task.title}")
            appendLine("Kiváltó esemény: $triggerContext")
            appendLine("Utasítás: ${task.actionPrompt}")
            appendLine("Hajtsd végre a szükséges lépéseket, és adj tömör, jól olvasható magyar összefoglalót.")
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))

        val result = runAgentLoop(messages) {}
        val now = System.currentTimeMillis()

        db.taskDao().recordExecution(task.id, now, result.replyText.take(500))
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

        val prefix = if (manualTest) "${task.title} (teszt)" else task.title
        db.chatDao().insert(
            ChatMessageEntity(
                role = "task_event",
                content = "$prefix — $triggerContext\n\n${result.replyText}",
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
        onStatus: (String) -> Unit
    ): AgentRunResult {
        val tools = toolRegistry.getToolsSchema()
        val traces = mutableListOf<ToolTrace>()

        return try {
            var finalReply = ""
            for (step in 1..8) {
                onStatus(if (step == 1) "Gondolkodom..." else "Feldolgozás...")
                val resp = client.chatCompletion(messages, tools)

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
                            argumentsSummary = tc.argumentsJson.take(160),
                            resultSummary = toolResult.take(220),
                            success = ok
                        )
                    )
                    messages.put(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", tc.id)
                        put("content", toolResult)
                    })
                }
            }

            if (finalReply.isBlank()) finalReply = "Elvégeztem a kért műveletet."

            AgentRunResult(
                replyText = finalReply,
                toolTraces = traces,
                success = true
            )
        } catch (e: Exception) {
            AgentRunResult(
                replyText = "Hiba történt: ${e.message ?: "Ismeretlen hiba"}",
                toolTraces = traces,
                success = false
            )
        }
    }

    private suspend fun buildSystemPrompt(): String {
        val s = settingsStore.current()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale("hu", "HU"))
        val tasks = db.taskDao().getAll()
        val activeTasks = tasks.count { it.enabled }
        val googleState = if (s.isGoogleConnected) "csatlakoztatva (${s.googleEmail.ifBlank { "aktív" }})" else "nincs csatlakoztatva"

        return buildString {
            appendLine("Te a felhasználó személyes Android Asszisztense vagy. Mindig természetes, tömör magyar nyelven válaszolj. Soha ne említs modellneveket vagy technikai belső részleteket.")
            appendLine("Aktuális idő: ${fmt.format(Date())}")
            appendLine("Aktív háttérfeladatok: $activeTasks | Google fiók: $googleState")
            appendLine()
            appendLine("SZABÁLYOK:")
            appendLine("1. Ha a felhasználó feltételes, helyhez, időponthoz, értesítéshez vagy eseményhez kötött kérést mond (pl. 'ha a Pólus közelében vagyok küldj értesítést', 'minden reggel 8-kor nézd meg a leveleimet'), MINDIG hívd meg a `create_task` eszközt, hogy megjelenjen a Feladatok listában kapcsolóval.")
            appendLine("2. Jegyzetekhez a `search_phone_notes` eszközt használd, amely a telefon saját Jegyzetek alkalmazásából olvas.")
            appendLine("3. Gmail, Google Naptár, Google Sheets, Google Drive és Google Tasks műveletekhez használd a megfelelő Google eszközöket.")
            appendLine("4. Válaszolj lényegre törően, felesleges körítés nélkül.")
        }
    }

    private fun buildAutonomousSystemPrompt(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale("hu", "HU"))
        return "Te a felhasználó háttérben futó Android Asszisztense vagy. Idő: ${fmt.format(Date())}. Hajtsd végre a kiváltott feladatot, és írj rövid, értesítésben jól olvasható magyar választ."
    }

    companion object {
        fun localizeToolName(name: String): String = when (name) {
            "create_task" -> "Feladat létrehozása"
            "list_tasks" -> "Feladatok lekérése"
            "toggle_task" -> "Feladat állapotának módosítása"
            "delete_task" -> "Feladat törlése"
            "search_phone_notes" -> "Telefon jegyzeteinek olvasása"
            "open_phone_notes_app" -> "Jegyzetek megnyitása"
            "gmail_search" -> "Gmail keresés"
            "gmail_read" -> "Levél olvasása"
            "gmail_send" -> "Email küldése"
            "google_calendar_list" -> "Naptár lekérése"
            "google_calendar_create" -> "Naptáresemény mentése"
            "google_drive_search" -> "Google Drive keresés"
            "google_sheets_read" -> "Google Sheets olvasása"
            "google_sheets_append" -> "Google Sheets írása"
            "google_tasks_list" -> "Google Tasks lekérése"
            "google_tasks_create" -> "Google Tasks mentése"
            "get_current_location" -> "Helyzet lekérése"
            "search_nearby_places" -> "Közeli helyek keresése"
            "save_named_place" -> "Helyszín mentése"
            "get_weather" -> "Időjárás lekérése"
            "get_device_status" -> "Eszközállapot"
            "toggle_flashlight" -> "Zseblámpa"
            "set_volume" -> "Hangerő"
            "set_ringer_mode" -> "Csengési mód"
            "set_brightness" -> "Fényerő"
            "search_contacts" -> "Névjegyek"
            "make_phone_call" -> "Hívás"
            "send_sms" -> "SMS küldés"
            "set_alarm" -> "Ébresztő"
            "set_timer" -> "Időzítő"
            "launch_app" -> "Alkalmazás indítása"
            "send_notification" -> "Értesítés küldése"
            "get_recent_notifications" -> "Értesítések olvasása"
            "get_screen_text" -> "Képernyő olvasása"
            "web_search" -> "Keresés"
            else -> name
        }
    }
}
