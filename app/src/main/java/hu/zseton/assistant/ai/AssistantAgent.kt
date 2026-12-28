package hu.zseton.assistant.ai

import android.content.Context
import com.google.gson.Gson
import hu.zseton.assistant.data.AppDatabase
import hu.zseton.assistant.data.ChatMessageEntity
import hu.zseton.assistant.data.InventoryItemEntity
import hu.zseton.assistant.data.InventoryStatus
import hu.zseton.assistant.data.SettingsStore
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TaskLogEntity
import hu.zseton.assistant.data.ToolTrace
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.service.AssistantMonitorService
import hu.zseton.assistant.tools.NotificationHelper
import hu.zseton.assistant.tools.PhoneNotesHelper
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
        val invContext = buildInventoryPromptContext(trimmed)
        val sys = buildSystemPrompt() + if (invContext.isNotBlank()) "\n\n$invContext" else ""
        messages.put(JSONObject().put("role", "system").put("content", sys))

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

    /**
     * Handles a photo sent directly in Chat (e.g. fridge/pantry/product question).
     */
    suspend fun handleUserPhotoMessage(
        userText: String,
        imageDataUrl: String,
        onStatus: (String) -> Unit = {}
    ): AgentRunResult {
        val prompt = userText.trim().ifBlank { "Nézd meg a fotót és mondd el, mik láthatók rajta, miből van elég és mi fogyott el." }
        db.chatDao().insert(
            ChatMessageEntity(
                role = "user",
                content = "[Fotó] $prompt",
                timestamp = System.currentTimeMillis()
            )
        )

        val invContext = buildInventoryPromptContext(prompt)
        val sys = buildSystemPrompt() + if (invContext.isNotBlank()) "\n\n$invContext" else ""

        val contentArr = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", imageDataUrl)))

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", sys))
            .put(JSONObject().put("role", "user").put("content", contentArr))

        onStatus("Kép elemzése...")
        val tools = toolRegistry.getToolsSchemaForText("$prompt készlet", includeAllTaskTools = false, forAutonomousExecution = false)
        val result = runAgentLoop(messages, tools, onStatus)

        db.chatDao().insert(
            ChatMessageEntity(
                role = "assistant",
                content = result.replyText,
                toolCallsSummary = if (result.toolTraces.isNotEmpty()) gson.toJson(result.toolTraces) else null,
                timestamp = System.currentTimeMillis()
            )
        )
        return result
    }

    /**
     * Analyzes a photo of home items using Vision AI and returns a DRAFT list for user confirmation
     * (does NOT save to DB until the user reviews and approves it).
     */
    suspend fun detectInventoryFromPhoto(
        imageDataUrl: String
    ): Pair<List<InventoryItemEntity>, String?> {
        val prompt = """
            Nézd meg alaposan a fotót, és sorold fel a rajta látható termékeket az otthoni készlethez.
            FONTOS A MENNYISÉGEKNÉL:
            - Számold meg pontosan egyesével, hány darab/csomag/flakon/doboz látható minden egyes termékből!
            - Olvasd le a csomagolás kiszerelését is, ha látszik (pl. "4 db (4x100 g)", "2 flakon (2x500 ml)", "1 csomag (1 kg)", "1 db, kb. félig").
            - Ha több ugyanolyan termék van egymás mellett vagy mögött, egyetlen tételként add meg a pontos darabszámmal!
            Minden terméknél add meg:
            - "name": pontos magyar terméknév (márkával/típussal ha látszik)
            - "category": főkategória ("Alapélelmiszer", "Tejtermék", "Zöldség-gyümölcs", "Hús-felvágott", "Nasi", "Ital", "Fűszer", "Tisztálkodási szer", "Tisztítószer", "Egyéb")
            - "subcategory": alkategória (pl. "Sós nasi", "Édesség", "Fürdés", "Hajápolás", "Szájápolás", "Köret", "Sütés", "Üdítő")
            - "quantity": pontos darabszám és kiszerelés magyarul (pl. "4 db", "2 csomag (kb. 1 kg)", "1 flakon (kb. félig)")
            - "status": "eleg" (van bőven), "keves" (fogytán), vagy "elfogyott" (üres)
            Válaszolj KIZÁRÓLAG érvényes JSON tömbbel!
        """.trimIndent()

        val contentArr = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", imageDataUrl)))

        val messages = JSONArray()
            .put(JSONObject().put("role", "user").put("content", contentArr))

        return try {
            val resp = client.chatCompletion(messages, tools = null, temperature = 0.1, maxTokens = null)
            val parsedItems = parseInventoryJson(resp.content)
            if (parsedItems.isEmpty()) {
                val preview = resp.content.trim().take(120)
                val msg = if (preview.isBlank()) {
                    "Üres válasz érkezett a képelemzéstől. Próbáld újra!"
                } else {
                    "Nem sikerült listát kinyerni a képből ($preview)"
                }
                emptyList<InventoryItemEntity>() to msg
            } else {
                parsedItems to null
            }
        } catch (e: Exception) {
            emptyList<InventoryItemEntity>() to "Képelemzési hiba: ${e.message ?: "Ismeretlen hiba"}"
        }
    }

    /**
     * Saves the user-reviewed and confirmed inventory items into Room DB (upserting by normalized name).
     */
    suspend fun saveConfirmedInventoryItems(items: List<InventoryItemEntity>): String {
        if (items.isEmpty()) return "Nem lett mentve tétel."
        val existing = db.inventoryDao().getAll()
        val now = System.currentTimeMillis()
        for (item in items) {
            val cleanName = item.name.trim()
            if (cleanName.isBlank()) continue
            val norm = PhoneNotesHelper.normalize(cleanName)
            val match = existing.firstOrNull { PhoneNotesHelper.normalize(it.name) == norm }
            if (match != null) {
                db.inventoryDao().update(
                    match.copy(
                        location = item.location.trim().ifBlank { match.location },
                        quantity = item.quantity.trim(),
                        status = item.status,
                        updatedAt = now
                    )
                )
            } else {
                db.inventoryDao().insert(
                    item.copy(
                        name = cleanName,
                        location = item.location.trim().ifBlank { "Egyéb" },
                        quantity = item.quantity.trim(),
                        updatedAt = now
                    )
                )
            }
        }
        return "${items.size} tétel hozzáadva a készlethez."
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
            val resp = client.chatCompletion(messages, toolRegistry.getCreateTaskOnlySchema(), temperature = 0.1, maxTokens = 1500)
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

        val inventoryContext = buildInventoryPromptContext(task.actionPrompt)
        val userPrompt = buildString {
            appendLine("Kiváltó esemény: $triggerContext")
            appendLine("Végrehajtandó feladat: ${task.actionPrompt}")
            if (inventoryContext.isNotBlank()) {
                appendLine()
                appendLine(inventoryContext)
            }
            if (historyContext.isNotBlank()) append(historyContext)
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", sysPrompt))
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))

        // Only pass data-reading tools (never create_task / send_notification!)
        val tools = toolRegistry.getToolsSchemaForText(task.actionPrompt, includeAllTaskTools = false, forAutonomousExecution = true)
        val result = runAgentLoop(messages, tools, onStatus = {}, maxTokens = 3500)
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
        onStatus: (String) -> Unit,
        maxTokens: Int = 2400
    ): AgentRunResult {
        val traces = mutableListOf<ToolTrace>()

        return try {
            var finalReply = ""
            val activeTools = if (tools.length() > 0) tools else null
            for (step in 1..6) {
                onStatus(if (step == 1) "Gondolkodom..." else "Feldolgozás...")
                val resp = client.chatCompletion(messages, activeTools, maxTokens = maxTokens)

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
                    val fallbackResp = client.chatCompletion(messages, tools = null, maxTokens = maxTokens)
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

    private suspend fun buildInventoryPromptContext(queryText: String): String {
        val t = queryText.lowercase(Locale.getDefault())
        val isRelevant = listOf(
            "bevásárl", "bevasarl", "lista", "recept", "főz", "foz", "étkez", "etkez", "menü", "menu",
            "bolt", "spájz", "spajz", "hűtő", "huto", "készlet", "keszlet", "otthon",
            "tisztálkod", "tisztalkod", "tisztító", "tisztito", "sampon", "tusfürd", "fogkrém",
            "venni", "vásárol", "vasarol", "hiány", "hiany", "elfogy"
        ).any { t.contains(it) }
        if (!isRelevant) return ""

        val items = db.inventoryDao().getAll()
        if (items.isEmpty()) return ""

        val enough = items.filter { it.status == InventoryStatus.ENOUGH }
        val need = items.filter { it.status != InventoryStatus.ENOUGH }

        return buildString {
            appendLine("OTTHONI KÉSZLET (a felhasználó fotói alapján — GONDOLKOZZ ÉS SZÁMOLJ VELE!):")
            if (enough.isNotEmpty()) {
                appendLine("Van belőle itthon elegendő (NE írd fel a bevásárlólistára, vagy ha nagyobb mennyiség kell, vond le az itthoni készletet):")
                enough.groupBy { it.location }.forEach { (loc, list) ->
                    val joined = list.joinToString(", ") {
                        if (it.quantity.isNotBlank()) "${it.name} (${it.quantity})" else it.name
                    }
                    appendLine("- [$loc] $joined")
                }
            }
            if (need.isNotEmpty()) {
                appendLine("Fogytán vagy elfogyott itthon (érdemes felírni a bevásárlólistára / külön jelezni):")
                need.groupBy { it.location }.forEach { (loc, list) ->
                    val joined = list.joinToString(", ") {
                        val st = if (it.status == InventoryStatus.OUT) "elfogyott" else "fogytán"
                        if (it.quantity.isNotBlank()) "${it.name} (${it.quantity}, $st)" else "${it.name} ($st)"
                    }
                    appendLine("- [$loc] $joined")
                }
            }
            appendLine("Fontos: a válasz végén röviden említsd meg, miket hagytál ki a listáról azért, mert már van belőle itthon elég.")
        }.trim()
    }

    private fun buildSystemPrompt(): String {
        val cal = Calendar.getInstance()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale("hu", "HU"))
        return "Személyes Android Asszisztens vagy. Magyarul, érthetően válaszolj, emojik nélkül. Idő: ${fmt.format(cal.time)} (${cal.get(Calendar.WEEK_OF_YEAR)}. hét). SOHA ne indíts hívást és ne küldj SMS-t/emailt kifejezett kérés nélkül. Feltételes/helyalapú/időzített kérésnél hívd a create_task eszközt."
    }

    companion object {
        fun parseInventoryJson(raw: String, fallbackLocation: String = "Egyéb"): List<InventoryItemEntity> {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val out = mutableListOf<InventoryItemEntity>()
            val startIdx = cleaned.indexOf('[')
            val endIdx = cleaned.lastIndexOf(']')
            if (startIdx >= 0 && endIdx > startIdx) {
                val jsonSlice = cleaned.substring(startIdx, endIdx + 1)
                try {
                    val arr = JSONArray(jsonSlice)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val name = obj.optString("name").trim()
                        if (name.isBlank()) continue
                        val cat = obj.optString("category", "").trim()
                            .ifBlank { obj.optString("location", fallbackLocation).trim() }
                            .ifBlank { fallbackLocation }
                        val sub = obj.optString("subcategory", "").trim()
                        val loc = if (sub.isNotBlank() && !cat.contains(">")) "$cat > $sub" else cat
                        val qty = obj.optString("quantity", "").trim()
                        val rawStatus = obj.optString("status", InventoryStatus.ENOUGH).trim().lowercase(Locale.getDefault())
                        val status = when {
                            rawStatus.contains("elfogy") || rawStatus == "out" -> InventoryStatus.OUT
                            rawStatus.contains("keves") || rawStatus.contains("kevés") || rawStatus.contains("fogy") || rawStatus == "low" -> InventoryStatus.LOW
                            else -> InventoryStatus.ENOUGH
                        }
                        out.add(
                            InventoryItemEntity(
                                location = loc,
                                name = name,
                                quantity = qty,
                                status = status
                            )
                        )
                    }
                } catch (_: Exception) {
                }
            }
            // Fallback: parse plain bullet lines if model replied in text instead of JSON
            if (out.isEmpty() && cleaned.isNotBlank()) {
                cleaned.lines().forEach { line ->
                    val stripped = line.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim()
                    if (stripped.length in 2..80 && !stripped.startsWith("{") && !stripped.startsWith("]") && !stripped.startsWith("[")) {
                        val parts = stripped.split(":", "–", "-", limit = 2)
                        val name = parts[0].replace("**", "").trim()
                        val qty = if (parts.size > 1) parts[1].replace("**", "").trim() else "1 db"
                        if (name.length >= 2) {
                            out.add(InventoryItemEntity(location = fallbackLocation, name = name, quantity = qty, status = InventoryStatus.ENOUGH))
                        }
                    }
                }
            }
            return out
        }

        fun localizeToolName(name: String): String = when (name) {
            "get_home_inventory" -> "Otthoni készlet"
            "update_home_inventory" -> "Készlet frissítése"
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
