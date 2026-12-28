package hu.zseton.assistant.tools

import android.content.Context
import hu.zseton.assistant.data.AppDatabase
import hu.zseton.assistant.data.InventoryItemEntity
import hu.zseton.assistant.data.InventoryStatus
import hu.zseton.assistant.data.SavedPlaceEntity
import hu.zseton.assistant.data.SettingsStore
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.google.GoogleWorkspaceClient
import hu.zseton.assistant.service.AssistantAccessibilityService
import hu.zseton.assistant.service.AssistantMonitorService
import hu.zseton.assistant.service.AssistantNotificationListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ToolRegistry(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    private val locationHelper: LocationAndPoiHelper,
    private val deviceHelper: DeviceControlHelper,
    private val phoneNotesHelper: PhoneNotesHelper,
    private val googleClient: GoogleWorkspaceClient,
    private val ttsManager: TtsManager
) {
    /**
     * Dedicated single-tool schema for parsing a natural-language task prompt into a background watcher.
     */
    fun getCreateTaskOnlySchema(): JSONArray = JSONArray().apply {
        put(toolDef(
            "create_task",
            "Create an active background watcher task.",
            JSONObject()
                .put("title", p("string"))
                .put("description", p("string"))
                .put("trigger_type", pEnum(listOf(
                    TriggerTypes.LOCATION_GEOFENCE, TriggerTypes.NEARBY_POI,
                    TriggerTypes.SCHEDULE_DAILY, TriggerTypes.SCHEDULE_INTERVAL,
                    TriggerTypes.SCHEDULE_ONCE, TriggerTypes.NOTIFICATION,
                    TriggerTypes.WIFI_CONNECTED, TriggerTypes.BATTERY_LEVEL
                )))
                .put("trigger_config", p("object", "place_name/radius_meters/on_enter | poi_category/radius_meters | trigger_at_iso ('yyyy-MM-dd HH:mm') | hour/minute | interval_minutes | app_contains/text_contains | ssid | below_percent"))
                .put("action_prompt", p("string")),
            listOf("title", "trigger_type", "trigger_config", "action_prompt")
        ))
    }

    /**
     * Token-efficient dynamic tool selector: only sends tool schemas relevant to the message
     * so input tokens stay ~300-800 instead of 5000+.
     */
    fun getToolsSchemaForText(
        text: String,
        includeAllTaskTools: Boolean = false,
        forAutonomousExecution: Boolean = false
    ): JSONArray {
        val t = text.lowercase(Locale.getDefault())
        val arr = JSONArray()

        // Never expose create_task/toggle_task/delete_task during autonomous execution!
        if (!forAutonomousExecution && (includeAllTaskTools || containsAny(t, "ha ", "amikor", "közel", "kozel", "figyel", "feladat", "minden ", "reggel", "este", "értesít", "ertesit", "szólj", "szolj", "kapcsold", "töröl", "torol"))) {
            arr.put(toolDef("create_task", "Create background watcher task.", JSONObject()
                .put("title", p("string"))
                .put("description", p("string"))
                .put("trigger_type", pEnum(listOf(
                    TriggerTypes.LOCATION_GEOFENCE, TriggerTypes.NEARBY_POI,
                    TriggerTypes.SCHEDULE_DAILY, TriggerTypes.SCHEDULE_INTERVAL,
                    TriggerTypes.SCHEDULE_ONCE, TriggerTypes.NOTIFICATION,
                    TriggerTypes.WIFI_CONNECTED, TriggerTypes.BATTERY_LEVEL
                )))
                .put("trigger_config", p("object", "place_name/radius_meters/on_enter | poi_category/radius_meters | trigger_at_iso ('yyyy-MM-dd HH:mm') | hour/minute | interval_minutes | app_contains/text_contains | ssid | below_percent"))
                .put("action_prompt", p("string")),
                listOf("title", "trigger_type", "action_prompt")))
            arr.put(toolDef("list_tasks", "List tasks.", JSONObject()))
            arr.put(toolDef("toggle_task", "Enable/disable task.", JSONObject()
                .put("title", p("string")).put("enabled", p("boolean")), listOf("enabled")))
            arr.put(toolDef("delete_task", "Delete task.", JSONObject().put("title", p("string"))))
        }

        if (containsAny(t, "jegyzet", "felírt", "felirt", "fájl", "fajl", "dokumentum") ||
            (!forAutonomousExecution && containsAny(t, "lista"))
        ) {
            arr.put(toolDef("search_phone_notes", "Search phone Notes app.", JSONObject().put("query", p("string"))))
            arr.put(toolDef("open_phone_notes_app", "Open phone Notes app.", JSONObject()))
            arr.put(toolDef("list_device_files", "List storage dir.", JSONObject().put("path", p("string"))))
            arr.put(toolDef("read_device_file", "Read text file.", JSONObject().put("path", p("string")), listOf("path")))
        }

        if (containsAny(t, "spájz", "spajz", "hűtő", "huto", "készlet", "keszlet", "otthon", "tisztálkod", "tisztalkod", "fürdő", "furdo", "bevásárl", "bevasarl", "elfogyott", "fogyott", "hiány", "hiany", "rizs", "tej", "sampon", "tusfürdő", "fogkrém")) {
            arr.put(toolDef("get_home_inventory", "Get photographed home inventory (pantry, fridge, toiletries).", JSONObject().put("location", p("string"))))
            if (!forAutonomousExecution) {
                arr.put(toolDef("update_home_inventory", "Add or update home inventory item status (eleg/keves/elfogyott).", JSONObject()
                    .put("name", p("string"))
                    .put("location", p("string"))
                    .put("quantity", p("string"))
                    .put("status", pEnum(listOf(InventoryStatus.ENOUGH, InventoryStatus.LOW, InventoryStatus.OUT))),
                    listOf("name", "status")))
            }
        }

        if (containsAnyWord(t, "gmail", "email", "e-mail", "levelet", "leveleim", "leveleimet", "mail")) {
            arr.put(toolDef("gmail_search", "Search Gmail.", JSONObject().put("query", p("string")).put("max_results", p("integer"))))
            arr.put(toolDef("gmail_read", "Read Gmail by id.", JSONObject().put("message_id", p("string")), listOf("message_id")))
            if (!forAutonomousExecution || containsAny(t, "emailt küld", "e-mailt küld", "levelet küld", "küldj email", "küldj e-mail")) {
                arr.put(toolDef("gmail_send", "Send Gmail.", JSONObject().put("to", p("string")).put("subject", p("string")).put("body", p("string")), listOf("to", "subject", "body")))
            }
        }

        if (containsAny(t, "naptár", "naptar", "esemény", "esemeny", "találkozó", "talalkozo", "programom", "programjaim")) {
            arr.put(toolDef("google_calendar_list", "List calendar events.", JSONObject().put("days_ahead", p("integer"))))
            arr.put(toolDef("google_calendar_create", "Create calendar event.", JSONObject()
                .put("title", p("string")).put("start_iso", p("string", "yyyy-MM-dd HH:mm")).put("duration_minutes", p("integer")).put("location", p("string")),
                listOf("title", "start_iso")))
        }

        if (containsAny(t, "sheet", "táblázat", "tablazat", "drive", "excel", "google task", "teendő", "teendo")) {
            arr.put(toolDef("google_drive_search", "Search Google Drive.", JSONObject().put("query", p("string")), listOf("query")))
            arr.put(toolDef("google_sheets_read", "Read Sheet range.", JSONObject().put("spreadsheet_id", p("string")).put("range", p("string")), listOf("spreadsheet_id")))
            arr.put(toolDef("google_sheets_append", "Append row to Sheet.", JSONObject()
                .put("spreadsheet_id", p("string")).put("range", p("string"))
                .put("values", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
                listOf("spreadsheet_id", "values")))
            arr.put(toolDef("google_tasks_list", "List Google Tasks.", JSONObject()))
            arr.put(toolDef("google_tasks_create", "Create Google Task.", JSONObject().put("title", p("string")).put("notes", p("string")), listOf("title")))
        }

        if (containsAny(t, "hol vagyok", "gps", "időjárás", "idojaras", "navigá", "naviga", "útvonal", "utvonal") ||
            (!forAutonomousExecution && containsAny(t, "közel", "kozel", "patika", "kávézó", "étterem", "etterem", "benzinkút"))
        ) {
            arr.put(toolDef("get_current_location", "Get GPS & address.", JSONObject()))
            arr.put(toolDef("search_nearby_places", "Find nearby places.", JSONObject().put("category_or_query", p("string")).put("radius_meters", p("integer")), listOf("category_or_query")))
            arr.put(toolDef("save_named_place", "Save named place.", JSONObject().put("name", p("string")).put("address", p("string")), listOf("name")))
            arr.put(toolDef("get_weather", "Get weather.", JSONObject().put("city", p("string"))))
            arr.put(toolDef("open_url_or_navigation", "Open URL or GPS navigation.", JSONObject().put("target", p("string")).put("is_navigation", p("boolean")), listOf("target")))
        }

        // Strict communication tools: NEVER trigger on substrings like "sorszáma" -> "szám"!
        // NEVER allow autonomous phone calls!
        val wantsSms = containsAnyWord(t, "sms", "sms-t", "smst")
        val wantsCall = !forAutonomousExecution && containsAny(t, "hívd fel", "hivd fel", "telefonál", "telefonal", "hívást indít", "hívj fel", "hivj fel")
        val wantsContacts = containsAny(t, "névjegy", "nevjegy", "telefonszám", "telefonszam")
        if (wantsSms || wantsCall || wantsContacts) {
            arr.put(toolDef("search_contacts", "Search contacts.", JSONObject().put("query", p("string")), listOf("query")))
            if (wantsCall) {
                arr.put(toolDef("make_phone_call", "Call phone number.", JSONObject().put("phone_number", p("string")), listOf("phone_number")))
            }
            if (wantsSms) {
                arr.put(toolDef("send_sms", "Send SMS.", JSONObject().put("phone_number", p("string")).put("message", p("string")), listOf("phone_number", "message")))
            }
        }

        if (containsAny(t, "zseblámpa", "zseblampa", "vaku", "hangerő", "hangero", "némít", "nemit", "rezg", "fényerő", "fenyero", "ébreszt", "ebreszt", "időzít", "idozit", "nyisd", "indít", "indit", "akku", "wifi", "wi-fi", "állapot", "allapot", "képernyő", "kepernyo", "olvasd fel") ||
            (!forAutonomousExecution && containsAny(t, "értesít", "ertesit"))
        ) {
            arr.put(toolDef("get_device_status", "Get battery/wifi/volume/time.", JSONObject()))
            arr.put(toolDef("toggle_flashlight", "Flashlight on/off.", JSONObject().put("enabled", p("boolean")), listOf("enabled")))
            arr.put(toolDef("set_volume", "Set volume 0..100.", JSONObject().put("stream", p("string")).put("percent", p("integer")), listOf("stream", "percent")))
            arr.put(toolDef("set_ringer_mode", "normal/vibrate/silent.", JSONObject().put("mode", p("string")), listOf("mode")))
            arr.put(toolDef("set_brightness", "Brightness 1..100.", JSONObject().put("percent", p("integer")), listOf("percent")))
            arr.put(toolDef("set_alarm", "Set alarm.", JSONObject().put("hour", p("integer")).put("minute", p("integer")).put("message", p("string")), listOf("hour", "minute")))
            arr.put(toolDef("set_timer", "Start timer.", JSONObject().put("seconds", p("integer")).put("message", p("string")), listOf("seconds")))
            arr.put(toolDef("launch_app", "Launch app by name.", JSONObject().put("app_name", p("string")), listOf("app_name")))
            if (!forAutonomousExecution) {
                arr.put(toolDef("send_notification", "Show interactive notification.", JSONObject().put("title", p("string")).put("message", p("string")), listOf("title", "message")))
            }
            arr.put(toolDef("get_recent_notifications", "Read recent notifications.", JSONObject().put("limit", p("integer"))))
            arr.put(toolDef("get_screen_text", "Read screen text.", JSONObject()))
            arr.put(toolDef("speak_text", "Speak text aloud.", JSONObject().put("text", p("string")), listOf("text")))
        }

        if (containsAny(t, "keress", "google", "mi az", "ki az", "hír", "hir", "árfolyam", "arfolyam", "web", "neten")) {
            arr.put(toolDef("web_search", "Search the web.", JSONObject().put("query", p("string")), listOf("query")))
        }

        return arr
    }

    private fun containsAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it) }

    private fun containsAnyWord(text: String, vararg words: String): Boolean =
        words.any { w -> Regex("(?<![\\p{L}\\p{N}])${Regex.escape(w)}(?![\\p{L}\\p{N}])").containsMatchIn(text) }

    suspend fun execute(name: String, argsJson: String): Pair<Boolean, String> {
        val args = try {
            if (argsJson.isBlank()) JSONObject() else JSONObject(argsJson)
        } catch (_: Exception) {
            JSONObject()
        }

        return try {
            val output = when (name) {
                "create_task" -> execCreateTask(args)
                "list_tasks" -> execListTasks()
                "toggle_task" -> execToggleTask(args)
                "delete_task" -> execDeleteTask(args)

                "search_phone_notes" -> phoneNotesHelper.searchPhoneNotes(args.optString("query", ""))
                "open_phone_notes_app" -> phoneNotesHelper.openPhoneNotesApp()
                "get_home_inventory" -> execGetHomeInventory(args)
                "update_home_inventory" -> execUpdateHomeInventory(args)
                "list_device_files" -> deviceHelper.listDeviceFiles(args.optString("path", "")).toString()
                "read_device_file" -> deviceHelper.readDeviceFile(args.optString("path", ""))

                "gmail_search" -> googleClient.gmailSearch(args.optString("query", "in:inbox"), args.optInt("max_results", 10))
                "gmail_read" -> googleClient.gmailReadMessage(args.optString("message_id", ""))
                "gmail_send" -> googleClient.gmailSendEmail(
                    args.optString("to", ""),
                    args.optString("subject", ""),
                    args.optString("body", "")
                )
                "google_calendar_list" -> execCalendarList(args)
                "google_calendar_create" -> execCalendarCreate(args)
                "google_drive_search" -> googleClient.driveSearchFiles(args.optString("query", ""))
                "google_sheets_read" -> googleClient.sheetsReadRange(
                    args.optString("spreadsheet_id", ""),
                    args.optString("range", "A1:Z50")
                )
                "google_sheets_append" -> execSheetsAppend(args)
                "google_tasks_list" -> googleClient.tasksList()
                "google_tasks_create" -> googleClient.tasksCreate(
                    args.optString("title", ""),
                    args.optString("notes", "")
                )

                "get_current_location" -> execGetLocation()
                "search_nearby_places" -> execSearchNearby(args)
                "save_named_place" -> execSavePlace(args)
                "get_weather" -> execGetWeather(args)

                "get_device_status" -> deviceHelper.getDeviceStatus().toString()
                "toggle_flashlight" -> deviceHelper.toggleFlashlight(args.optBoolean("enabled", false))
                "set_volume" -> deviceHelper.setVolume(args.optString("stream", "media"), args.optInt("percent", 50))
                "set_ringer_mode" -> deviceHelper.setRingerMode(args.optString("mode", "normal"))
                "set_brightness" -> deviceHelper.setBrightness(args.optInt("percent", 50))
                "search_contacts" -> deviceHelper.searchContacts(args.optString("query", "")).toString()
                "make_phone_call" -> deviceHelper.makePhoneCall(args.optString("phone_number", ""))
                "send_sms" -> deviceHelper.sendSms(args.optString("phone_number", ""), args.optString("message", ""))
                "set_alarm" -> deviceHelper.setAlarm(
                    args.optInt("hour", 7),
                    args.optInt("minute", 0),
                    args.optString("message", "Ébresztő")
                )
                "set_timer" -> deviceHelper.setTimer(
                    args.optInt("seconds", 60),
                    args.optString("message", "Időzítő")
                )
                "launch_app" -> deviceHelper.launchApp(args.optString("app_name", ""))
                "open_url_or_navigation" -> deviceHelper.openUrlOrNavigation(
                    args.optString("target", ""),
                    args.optBoolean("is_navigation", false)
                )
                "send_notification" -> {
                    NotificationHelper.showInteractiveAlert(
                        context = context,
                        title = args.optString("title", "Asszisztens"),
                        message = args.optString("message", "")
                    )
                    "Értesítés elküldve."
                }
                "get_recent_notifications" -> execGetRecentNotifications(args)
                "get_screen_text" -> {
                    AssistantAccessibilityService.instance?.readScreenText()
                        ?: "A Kisegítő szolgáltatás nincs bekapcsolva."
                }
                "speak_text" -> {
                    ttsManager.speak(args.optString("text", ""))
                    "Felolvasás elindítva."
                }
                "web_search" -> deviceHelper.webSearch(args.optString("query", ""))
                else -> "Ismeretlen művelet: $name"
            }
            true to output
        } catch (e: Exception) {
            false to (e.message ?: "Hiba történt.")
        }
    }

    private suspend fun execCreateTask(args: JSONObject): String {
        val title = args.optString("title").ifBlank { "Új feladat" }
        val desc = args.optString("description", "")
        val enabled = args.optBoolean("enabled", true)
        val triggerType = args.optString("trigger_type", "").uppercase(Locale.US)
        if (triggerType.isBlank() || triggerType == "MANUAL") {
            return "Hiba: konkrét automatikus kiváltó feltétel szükséges (helyszín, időpont, értesítés, Wi-Fi vagy akkumulátor)."
        }
        val configObj = args.optJSONObject("trigger_config") ?: JSONObject()

        if (triggerType == TriggerTypes.LOCATION_GEOFENCE && (!configObj.has("latitude") || !configObj.has("longitude"))) {
            val placeName = configObj.optString("place_name")
            if (placeName.isNotBlank()) {
                val saved = db.savedPlaceDao().findByName(placeName)
                if (saved != null) {
                    configObj.put("latitude", saved.latitude)
                    configObj.put("longitude", saved.longitude)
                    if (!configObj.has("radius_meters")) configObj.put("radius_meters", saved.radiusMeters)
                } else {
                    val geo = locationHelper.geocodeAddress(placeName)
                        ?: locationHelper.geocodeAddress("$placeName, Magyarország")
                    if (geo != null) {
                        configObj.put("latitude", geo.latitude)
                        configObj.put("longitude", geo.longitude)
                    }
                }
            }
        }

        if (triggerType == TriggerTypes.SCHEDULE_ONCE && !configObj.has("trigger_at_ms")) {
            val iso = configObj.optString("trigger_at_iso").ifBlank { configObj.optString("time") }
            val parsed = parseIsoDateTime(iso) ?: parseHourMinuteTodayOrTomorrow(
                configObj.optInt("hour", -1),
                configObj.optInt("minute", -1)
            )
            if (parsed != null) {
                configObj.put("trigger_at_ms", parsed)
                if (!configObj.has("trigger_at_iso")) {
                    configObj.put("trigger_at_iso", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(parsed)))
                }
            }
        }

        val entity = TaskEntity(
            title = title,
            description = desc,
            enabled = enabled,
            triggerType = triggerType,
            triggerConfigJson = configObj.toString(),
            actionPrompt = args.optString("action_prompt", desc.ifBlank { title }),
            cooldownMinutes = args.optInt("cooldown_minutes", 60).coerceAtLeast(1),
            notifyUser = args.optBoolean("notify_user", true),
            speakAloud = args.optBoolean("speak_aloud", false)
        )
        val id = db.taskDao().insert(entity)
        hu.zseton.assistant.service.TaskAlarmScheduler.scheduleTask(context, entity.copy(id = id))
        AssistantMonitorService.syncWithTasks(context)

        return JSONObject().apply {
            put("status", "created")
            put("task_id", id)
            put("title", title)
            put("enabled", enabled)
            put("trigger_type", triggerType)
            if (triggerType == TriggerTypes.LOCATION_GEOFENCE) {
                put("has_coordinates", configObj.has("latitude") && configObj.has("longitude"))
            }
        }.toString()
    }

    private suspend fun execListTasks(): String {
        val tasks = db.taskDao().getAll()
        val arr = JSONArray()
        for (t in tasks) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("enabled", t.enabled)
                put("trigger_type", t.triggerType)
            })
        }
        return arr.toString()
    }

    private suspend fun execToggleTask(args: JSONObject): String {
        val enabled = args.optBoolean("enabled", true)
        val id = args.optLong("task_id", -1L)
        val title = args.optString("title", "").trim().lowercase(Locale.getDefault())
        val target = (if (id > 0) db.taskDao().getById(id)
        else db.taskDao().getAll().firstOrNull { it.title.lowercase().contains(title) })
            ?: return "Nem találtam ilyen feladatot."
        db.taskDao().setEnabled(target.id, enabled)
        AssistantMonitorService.syncWithTasks(context)
        return "Feladat '${target.title}': ${if (enabled) "aktív" else "szüneteltetve"}."
    }

    private suspend fun execDeleteTask(args: JSONObject): String {
        val id = args.optLong("task_id", -1L)
        val title = args.optString("title", "").trim().lowercase(Locale.getDefault())
        val target = (if (id > 0) db.taskDao().getById(id)
        else db.taskDao().getAll().firstOrNull { it.title.lowercase().contains(title) })
            ?: return "Nem találtam ilyen feladatot."
        db.taskDao().deleteById(target.id)
        AssistantMonitorService.syncWithTasks(context)
        return "Feladat törölve: '${target.title}'."
    }

    private suspend fun execGetHomeInventory(args: JSONObject): String {
        val loc = args.optString("location", "").trim()
        val items = if (loc.isBlank()) db.inventoryDao().getAll() else db.inventoryDao().getByLocation(loc)
        if (items.isEmpty()) return "Még nincs felvett otthoni készlet. A Készlet fülön fotózhatod le a spájzot, hűtőt vagy tisztálkodási szereket."
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject()
                .put("location", it.location)
                .put("name", it.name)
                .put("quantity", it.quantity)
                .put("status", it.status))
        }
        return arr.toString()
    }

    private suspend fun execUpdateHomeInventory(args: JSONObject): String {
        val name = args.optString("name").trim()
        if (name.isBlank()) return "Add meg a termék nevét."
        val location = args.optString("location", "Spájz").ifBlank { "Spájz" }
        val status = args.optString("status", InventoryStatus.ENOUGH)
        val quantity = args.optString("quantity", "")
        val now = System.currentTimeMillis()

        val normName = PhoneNotesHelper.normalize(name)
        val existing = db.inventoryDao().getAll().firstOrNull {
            PhoneNotesHelper.normalize(it.name) == normName
        }
        if (existing != null) {
            db.inventoryDao().update(
                existing.copy(
                    location = if (args.has("location") && location.isNotBlank()) location else existing.location,
                    quantity = if (quantity.isNotBlank()) quantity else existing.quantity,
                    status = status,
                    updatedAt = now
                )
            )
            return "Készlet frissítve: ${existing.name} ($status)."
        } else {
            db.inventoryDao().insert(
                InventoryItemEntity(
                    location = location,
                    name = name,
                    quantity = quantity,
                    status = status,
                    updatedAt = now
                )
            )
            return "Készlethez adva: $name ($location, $status)."
        }
    }

    private suspend fun execCalendarList(args: JSONObject): String {
        val days = args.optInt("days_ahead", 7)
        return if (settingsStore.current().isGoogleConnected) {
            googleClient.calendarListEvents(days)
        } else {
            deviceHelper.getCalendarEvents(days).toString()
        }
    }

    private suspend fun execCalendarCreate(args: JSONObject): String {
        val title = args.optString("title", "Esemény")
        val startMs = parseIsoDateTime(args.optString("start_iso"))
            ?: return "Hibás dátumformátum ('yyyy-MM-dd HH:mm')."
        val duration = args.optInt("duration_minutes", 60)
        val location = args.optString("location", "")
        val desc = args.optString("description", "")
        return if (settingsStore.current().isGoogleConnected) {
            googleClient.calendarCreateEvent(title, startMs, duration, location, desc)
        } else {
            deviceHelper.createCalendarEvent(title, startMs, duration, location, desc)
        }
    }

    private suspend fun execSheetsAppend(args: JSONObject): String {
        val arr = args.optJSONArray("values") ?: JSONArray()
        val vals = (0 until arr.length()).map { arr.optString(it) }
        return googleClient.sheetsAppendRow(
            args.optString("spreadsheet_id", ""),
            args.optString("range", "A1"),
            vals
        )
    }

    private suspend fun execGetLocation(): String {
        if (!locationHelper.hasLocationPermission()) return "Nincs helymeghatározási engedély."
        val loc = locationHelper.getBestCurrentLocation() ?: return "Nem érhető el GPS pozíció."
        val address = locationHelper.reverseGeocode(loc.latitude, loc.longitude)
        return JSONObject().put("lat", loc.latitude).put("lon", loc.longitude).put("address", address).toString()
    }

    private suspend fun execSearchNearby(args: JSONObject): String {
        if (!locationHelper.hasLocationPermission()) return "Nincs helymeghatározási engedély."
        val loc = locationHelper.getBestCurrentLocation() ?: return "Nem érhető el GPS pozíció."
        val query = args.optString("category_or_query", "bolt")
        val radius = args.optInt("radius_meters", 500)
        val places = locationHelper.searchNearbyPlaces(loc.latitude, loc.longitude, query, radius)
        val arr = JSONArray()
        for (p in places) {
            arr.put(JSONObject().put("name", p.name).put("cat", p.category).put("dist_m", p.distanceMeters).put("addr", p.address))
        }
        return if (arr.length() == 0) "Nem található '$query' $radius m-en belül." else arr.toString()
    }

    private suspend fun execSavePlace(args: JSONObject): String {
        val name = args.optString("name").ifBlank { return "Add meg a hely nevét." }
        val addressInput = args.optString("address", "").trim()
        val radius = args.optInt("radius_meters", 150).coerceIn(50, 2000)
        val geo = if (addressInput.isNotBlank()) {
            locationHelper.geocodeAddress(addressInput) ?: return "Nem található cím: $addressInput"
        } else {
            locationHelper.getBestCurrentLocation() ?: return "Nem érhető el GPS pozíció."
        }
        val resolvedAddr = addressInput.ifBlank { locationHelper.reverseGeocode(geo.latitude, geo.longitude) }
        db.savedPlaceDao().insert(
            SavedPlaceEntity(name = name, address = resolvedAddr, latitude = geo.latitude, longitude = geo.longitude, radiusMeters = radius)
        )
        return "Hely elmentve: '$name' ($resolvedAddr)."
    }

    private suspend fun execGetWeather(args: JSONObject): String {
        val city = args.optString("city", "").trim()
        val geo = if (city.isNotBlank()) {
            locationHelper.geocodeAddress(city) ?: return "Nem található település: $city"
        } else {
            locationHelper.getBestCurrentLocation() ?: return "Nem érhető el GPS pozíció."
        }
        val weather = locationHelper.getWeather(geo.latitude, geo.longitude)
        weather.put("location", city.ifBlank { locationHelper.reverseGeocode(geo.latitude, geo.longitude) })
        return weather.toString()
    }

    private fun execGetRecentNotifications(args: JSONObject): String {
        if (!AssistantNotificationListener.isConnected) return "Az Értesítésfigyelő nincs engedélyezve."
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val list = AssistantNotificationListener.getRecent(limit)
        val fmt = SimpleDateFormat("HH:mm", Locale("hu", "HU"))
        val arr = JSONArray()
        for (n in list) {
            arr.put(JSONObject().put("app", n.appName).put("title", n.title).put("text", n.text).put("time", fmt.format(Date(n.timestamp))))
        }
        return if (arr.length() == 0) "Nincs rögzített értesítés." else arr.toString()
    }

    private fun parseIsoDateTime(input: String): Long? {
        val clean = input.trim()
        if (clean.isBlank()) return null
        // Support bare "HH:mm"
        val hmMatch = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(clean)
        if (hmMatch != null) {
            val h = hmMatch.groupValues[1].toIntOrNull() ?: return null
            val m = hmMatch.groupValues[2].toIntOrNull() ?: return null
            return parseHourMinuteTodayOrTomorrow(h, m)
        }
        val patterns = listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm:ss")
        for (p in patterns) {
            try {
                val d = SimpleDateFormat(p, Locale.US).parse(clean)
                if (d != null) return d.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun parseHourMinuteTodayOrTomorrow(hour: Int, minute: Int): Long? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, minute)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= System.currentTimeMillis() - 10_000L) {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun toolDef(name: String, desc: String, props: JSONObject, req: List<String> = emptyList()): JSONObject {
        val params = JSONObject().put("type", "object").put("properties", props)
        if (req.isNotEmpty()) params.put("required", JSONArray(req))
        return JSONObject().put("type", "function").put("function", JSONObject().put("name", name).put("description", desc).put("parameters", params))
    }

    private fun p(type: String, desc: String? = null): JSONObject =
        JSONObject().put("type", type).apply { if (!desc.isNullOrBlank()) put("description", desc) }

    private fun pEnum(values: List<String>): JSONObject =
        JSONObject().put("type", "string").put("enum", JSONArray(values))
}
