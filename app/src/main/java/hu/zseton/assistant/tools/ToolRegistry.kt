package hu.zseton.assistant.tools

import android.content.Context
import hu.zseton.assistant.data.AppDatabase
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
    fun getToolsSchema(): JSONArray = JSONArray().apply {
        // ---- TASKS / PROMPT-DRIVEN WATCHERS ----
        put(toolDef(
            name = "create_task",
            description = "Létrehoz egy automatikus, háttérben figyelt feladatot a Feladatok listába (be/kikapcsolható kapcsolóval). Használd bármilyen helyszínhez, közeli helyhez (pl. Pólus Center, kisbolt), időponthoz, értesítéshez, Wi-Fi-hez vagy akkumulátorhoz kötött kérésnél.",
            properties = JSONObject()
                .put("title", prop("string", "Rövid, letisztult cím (pl. 'Pólus Center értesítés')"))
                .put("description", prop("string", "Az eredeti felhasználói prompt vagy rövid leírás"))
                .put("enabled", prop("boolean", "Aktív legyen-e azonnal (alapértelmezett: true)"))
                .put("trigger_type", propEnum(
                    listOf(
                        TriggerTypes.LOCATION_GEOFENCE,
                        TriggerTypes.NEARBY_POI,
                        TriggerTypes.SCHEDULE_DAILY,
                        TriggerTypes.SCHEDULE_INTERVAL,
                        TriggerTypes.SCHEDULE_ONCE,
                        TriggerTypes.NOTIFICATION,
                        TriggerTypes.WIFI_CONNECTED,
                        TriggerTypes.BATTERY_LEVEL,
                        TriggerTypes.MANUAL
                    ),
                    "Kiváltó típus. Konkrét hely/üzletközpont/cím esetén (pl. 'Pólus Center', 'Otthon', 'Westend') használd a LOCATION_GEOFENCE típust place_name mezővel! Általános helytípusnál (pl. bármely kisbolt, gyógyszertár, benzinkút) használd a NEARBY_POI típust."
                ))
                .put("trigger_config", prop("object", """Kiváltó paraméterek JSON objektuma:
- LOCATION_GEOFENCE: {"place_name":"Pólus Center, Budapest","radius_meters":350,"on_enter":true}
- NEARBY_POI: {"poi_category":"kisbolt","keywords":["spar","coop","lidl"],"radius_meters":250}
- SCHEDULE_DAILY: {"hour":8,"minute":0}
- SCHEDULE_INTERVAL: {"interval_minutes":60}
- SCHEDULE_ONCE: {"trigger_at_iso":"2026-12-29 09:00"}
- NOTIFICATION: {"app_contains":"Messenger","text_contains":"sürgős"}
- WIFI_CONNECTED: {"ssid":"OtthoniWifi"}
- BATTERY_LEVEL: {"below_percent":20}"""))
                .put("action_prompt", prop("string", "A pontos feladat/prompt, amit végre kell hajtani aktiváláskor."))
                .put("cooldown_minutes", prop("integer", "Minimum szünet két riasztás között percben (alapértelmezett: 60)"))
                .put("notify_user", prop("boolean", "Küldjön-e interaktív értesítést (alapértelmezett: true)"))
                .put("speak_aloud", prop("boolean", "Felolvassa-e hangosan (alapértelmezett: false)")),
            required = listOf("title", "trigger_type", "action_prompt")
        ))

        put(toolDef(
            name = "list_tasks",
            description = "Kilistázza az összes feladatot és azok aktív/inaktív állapotát.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "toggle_task",
            description = "Be- vagy kikapcsol egy feladatot ID vagy cím alapján.",
            properties = JSONObject()
                .put("task_id", prop("integer", "Feladat ID"))
                .put("title", prop("string", "Feladat címe"))
                .put("enabled", prop("boolean", "true = aktív, false = kikapcsolva")),
            required = listOf("enabled")
        ))

        put(toolDef(
            name = "delete_task",
            description = "Töröl egy feladatot ID vagy cím alapján.",
            properties = JSONObject()
                .put("task_id", prop("integer", "Feladat ID"))
                .put("title", prop("string", "Feladat címe"))
        ))

        // ---- PHONE NOTES APP & FILES ----
        put(toolDef(
            name = "search_phone_notes",
            description = "Keres a telefon saját Jegyzetek alkalmazásának jegyzeteiben (Xiaomi Jegyzetek / Google Keep / Samsung Notes) és a tárhely szöveges fájljaiban. Üres query esetén minden elérhető jegyzetet visszaad.",
            properties = JSONObject()
                .put("query", prop("string", "Keresett szó (pl. 'bevásárló', 'teendő', vagy '' az összeshez)"))
        ))

        put(toolDef(
            name = "open_phone_notes_app",
            description = "Megnyitja a telefon saját Jegyzetek alkalmazását.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "list_device_files",
            description = "Kilistázza a telefon tárhelyének egy mappáját (pl. 'Documents', 'Download').",
            properties = JSONObject()
                .put("path", prop("string", "Relatív mappaútvonal"))
        ))

        put(toolDef(
            name = "read_device_file",
            description = "Elolvas egy szöveges fájlt a készülék tárhelyéről.",
            properties = JSONObject()
                .put("path", prop("string", "Fájl elérési útja")),
            required = listOf("path")
        ))

        // ---- GOOGLE WORKSPACE (GMAIL, CALENDAR, SHEETS, DRIVE, TASKS) ----
        put(toolDef(
            name = "gmail_search",
            description = "Keres a csatlakoztatott Google fiók Gmail levelei között (pl. 'is:unread', 'from:anna', 'számla').",
            properties = JSONObject()
                .put("query", prop("string", "Gmail keresőkifejezés (alapértelmezett: 'in:inbox')"))
                .put("max_results", prop("integer", "Max találatok száma (1..15)"))
        ))

        put(toolDef(
            name = "gmail_read",
            description = "Kiolvassa egy konkrét Gmail levél teljes tartalmát az ID-ja alapján.",
            properties = JSONObject()
                .put("message_id", prop("string", "Gmail üzenet ID")),
            required = listOf("message_id")
        ))

        put(toolDef(
            name = "gmail_send",
            description = "Emailt küld a felhasználó Gmail fiókjából.",
            properties = JSONObject()
                .put("to", prop("string", "Címzett email címe"))
                .put("subject", prop("string", "Tárgy"))
                .put("body", prop("string", "Üzenet szövege")),
            required = listOf("to", "subject", "body")
        ))

        put(toolDef(
            name = "google_calendar_list",
            description = "Lekéri a következő napok eseményeit a Google Naptárból (vagy a telefon naptárából ha a Google fiók nincs csatolva).",
            properties = JSONObject()
                .put("days_ahead", prop("integer", "Hány napra előre (alapértelmezett: 7)"))
        ))

        put(toolDef(
            name = "google_calendar_create",
            description = "Új eseményt hoz létre a Google Naptárban (vagy a telefon naptárában).",
            properties = JSONObject()
                .put("title", prop("string", "Esemény címe"))
                .put("start_iso", prop("string", "Kezdés: 'yyyy-MM-dd HH:mm'"))
                .put("duration_minutes", prop("integer", "Időtartam percben (alapértelmezett: 60)"))
                .put("location", prop("string", "Helyszín (opcionális)"))
                .put("description", prop("string", "Leírás (opcionális)")),
            required = listOf("title", "start_iso")
        ))

        put(toolDef(
            name = "google_drive_search",
            description = "Keres a Google Drive fájlok között (Google Sheets táblázatok, Docs dokumentumok ID-jának megkereséséhez).",
            properties = JSONObject()
                .put("query", prop("string", "Fájlnév részlet")),
            required = listOf("query")
        ))

        put(toolDef(
            name = "google_sheets_read",
            description = "Kiolvassa egy Google Sheets táblázat adott cellatartományát.",
            properties = JSONObject()
                .put("spreadsheet_id", prop("string", "Google Sheet fájl ID (google_drive_search-ből)"))
                .put("range", prop("string", "Tartomány pl. 'A1:F30' vagy 'Munkalap1!A1:E20'")),
            required = listOf("spreadsheet_id")
        ))

        put(toolDef(
            name = "google_sheets_append",
            description = "Új sort fűz hozzá egy Google Sheets táblázathoz.",
            properties = JSONObject()
                .put("spreadsheet_id", prop("string", "Google Sheet fájl ID"))
                .put("range", prop("string", "Tartomány pl. 'A1' vagy 'Munkalap1!A1'"))
                .put("values", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Az új sor celláinak listája")),
            required = listOf("spreadsheet_id", "values")
        ))

        put(toolDef(
            name = "google_tasks_list",
            description = "Kilistázza az aktív Google Tasks teendőket.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "google_tasks_create",
            description = "Új teendőt ad a Google Tasks listához.",
            properties = JSONObject()
                .put("title", prop("string", "Teendő neve"))
                .put("notes", prop("string", "Megjegyzés (opcionális)")),
            required = listOf("title")
        ))

        // ---- LOCATION, PLACES & WEATHER ----
        put(toolDef(
            name = "get_current_location",
            description = "Lekéri a telefon aktuális GPS koordinátáit és címét.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "search_nearby_places",
            description = "Megkeresi a jelenlegi pozíció közelében lévő helyeket (pl. kisbolt, gyógyszertár, benzinkút, kávézó).",
            properties = JSONObject()
                .put("category_or_query", prop("string", "Helytípus vagy név"))
                .put("radius_meters", prop("integer", "Sugár méterben (alapértelmezett: 500)")),
            required = listOf("category_or_query")
        ))

        put(toolDef(
            name = "save_named_place",
            description = "Elment egy elnevezett helyszínt (pl. Otthon, Munkahely).",
            properties = JSONObject()
                .put("name", prop("string", "Hely neve"))
                .put("address", prop("string", "Cím (üres = aktuális GPS)"))
                .put("radius_meters", prop("integer", "Sugár méterben (alapértelmezett: 150)")),
            required = listOf("name")
        ))

        put(toolDef(
            name = "get_weather",
            description = "Lekéri az aktuális időjárást a jelenlegi pozícióra vagy adott városra.",
            properties = JSONObject()
                .put("city", prop("string", "Város neve (opcionális)"))
        ))

        // ---- DEVICE CONTROL ----
        put(toolDef(
            name = "get_device_status",
            description = "Lekéri a telefon állapotát: idő, akkumulátor, Wi-Fi, hangerő, fényerő.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "toggle_flashlight",
            description = "Be- vagy kikapcsolja a zseblámpát.",
            properties = JSONObject()
                .put("enabled", prop("boolean", "true = be, false = ki")),
            required = listOf("enabled")
        ))

        put(toolDef(
            name = "set_volume",
            description = "Beállítja a hangerőt (media / ring / alarm / notification).",
            properties = JSONObject()
                .put("stream", prop("string", "media / ring / alarm / notification"))
                .put("percent", prop("integer", "0..100")),
            required = listOf("stream", "percent")
        ))

        put(toolDef(
            name = "set_ringer_mode",
            description = "Átállítja a csengési módot (normal / vibrate / silent).",
            properties = JSONObject()
                .put("mode", prop("string", "normal / vibrate / silent")),
            required = listOf("mode")
        ))

        put(toolDef(
            name = "set_brightness",
            description = "Beállítja a képernyő fényerejét (1..100%).",
            properties = JSONObject()
                .put("percent", prop("integer", "1..100")),
            required = listOf("percent")
        ))

        put(toolDef(
            name = "search_contacts",
            description = "Keres a telefon névjegyei között.",
            properties = JSONObject()
                .put("query", prop("string", "Név részlet")),
            required = listOf("query")
        ))

        put(toolDef(
            name = "make_phone_call",
            description = "Hívást indít.",
            properties = JSONObject()
                .put("phone_number", prop("string", "Telefonszám")),
            required = listOf("phone_number")
        ))

        put(toolDef(
            name = "send_sms",
            description = "SMS-t küld.",
            properties = JSONObject()
                .put("phone_number", prop("string", "Telefonszám"))
                .put("message", prop("string", "Üzenet")),
            required = listOf("phone_number", "message")
        ))

        put(toolDef(
            name = "set_alarm",
            description = "Ébresztőt állít be.",
            properties = JSONObject()
                .put("hour", prop("integer", "Óra 0..23"))
                .put("minute", prop("integer", "Perc 0..59"))
                .put("message", prop("string", "Címke")),
            required = listOf("hour", "minute")
        ))

        put(toolDef(
            name = "set_timer",
            description = "Időzítőt indít.",
            properties = JSONObject()
                .put("seconds", prop("integer", "Másodperc"))
                .put("message", prop("string", "Név")),
            required = listOf("seconds")
        ))

        put(toolDef(
            name = "launch_app",
            description = "Megnyit egy telepített alkalmazást név alapján.",
            properties = JSONObject()
                .put("app_name", prop("string", "Alkalmazás neve")),
            required = listOf("app_name")
        ))

        put(toolDef(
            name = "open_url_or_navigation",
            description = "Weboldalt nyit meg vagy GPS navigációt indít.",
            properties = JSONObject()
                .put("target", prop("string", "URL vagy úticél"))
                .put("is_navigation", prop("boolean", "true = navigáció, false = weboldal")),
            required = listOf("target")
        ))

        put(toolDef(
            name = "send_notification",
            description = "Interaktív értesítést és Dynamic Island buborékot jelenít meg a telefonon.",
            properties = JSONObject()
                .put("title", prop("string", "Cím"))
                .put("message", prop("string", "Üzenet")),
            required = listOf("title", "message")
        ))

        put(toolDef(
            name = "get_recent_notifications",
            description = "Kiolvassa a telefonra érkezett legutóbbi értesítéseket.",
            properties = JSONObject()
                .put("limit", prop("integer", "Darabszám (alapértelmezett: 15)"))
        ))

        put(toolDef(
            name = "get_screen_text",
            description = "Kiolvassa a telefon képernyőjén látható szövegeket.",
            properties = JSONObject()
        ))

        put(toolDef(
            name = "speak_text",
            description = "Hangosan felolvas egy szöveget.",
            properties = JSONObject()
                .put("text", prop("string", "Szöveg")),
            required = listOf("text")
        ))

        put(toolDef(
            name = "web_search",
            description = "Internetes információkeresés.",
            properties = JSONObject()
                .put("query", prop("string", "Keresőkifejezés")),
            required = listOf("query")
        ))
    }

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
                    "Interaktív értesítés elküldve."
                }
                "get_recent_notifications" -> execGetRecentNotifications(args)
                "get_screen_text" -> {
                    AssistantAccessibilityService.instance?.readScreenText()
                        ?: "A Kisegítő szolgáltatás nincs bekapcsolva a Beállításokban."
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
            false to (e.message ?: "Hiba történt a művelet közben.")
        }
    }

    private suspend fun execCreateTask(args: JSONObject): String {
        val title = args.optString("title").ifBlank { "Új feladat" }
        val desc = args.optString("description", "")
        val enabled = args.optBoolean("enabled", true)
        val triggerType = args.optString("trigger_type", TriggerTypes.MANUAL).uppercase(Locale.US)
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

        if (triggerType == TriggerTypes.SCHEDULE_ONCE && configObj.has("trigger_at_iso") && !configObj.has("trigger_at_ms")) {
            val parsed = parseIsoDateTime(configObj.optString("trigger_at_iso"))
            if (parsed != null) configObj.put("trigger_at_ms", parsed)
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
        AssistantMonitorService.syncWithTasks(context)

        return JSONObject().apply {
            put("status", "created")
            put("task_id", id)
            put("title", title)
            put("enabled", enabled)
            put("trigger_type", triggerType)
            put("trigger_config", configObj)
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
                put("action_prompt", t.actionPrompt)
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
        return "Feladat '${target.title}' állapota: ${if (enabled) "aktív" else "szüneteltetve"}."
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
            ?: return "Hibás dátumformátum ('yyyy-MM-dd HH:mm' szükséges)."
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
        if (!locationHelper.hasLocationPermission()) {
            return "Nincs helymeghatározási engedély."
        }
        val loc = locationHelper.getBestCurrentLocation()
            ?: return "Nem sikerült lekérni a GPS pozíciót."
        val address = locationHelper.reverseGeocode(loc.latitude, loc.longitude)
        return JSONObject().apply {
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("address", address)
        }.toString()
    }

    private suspend fun execSearchNearby(args: JSONObject): String {
        if (!locationHelper.hasLocationPermission()) return "Nincs helymeghatározási engedély."
        val loc = locationHelper.getBestCurrentLocation() ?: return "Nem érhető el GPS pozíció."
        val query = args.optString("category_or_query", "kisbolt")
        val radius = args.optInt("radius_meters", 500)
        val places = locationHelper.searchNearbyPlaces(loc.latitude, loc.longitude, query, radius)
        val arr = JSONArray()
        for (p in places) {
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("category", p.category)
                put("distance_meters", p.distanceMeters)
                put("address", p.address)
            })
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
            SavedPlaceEntity(
                name = name,
                address = resolvedAddr,
                latitude = geo.latitude,
                longitude = geo.longitude,
                radiusMeters = radius
            )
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
        if (!AssistantNotificationListener.isConnected) {
            return "Az Értesítésfigyelő nincs engedélyezve a Beállításokban."
        }
        val limit = args.optInt("limit", 15).coerceIn(1, 50)
        val list = AssistantNotificationListener.getRecent(limit)
        val fmt = SimpleDateFormat("HH:mm", Locale("hu", "HU"))
        val arr = JSONArray()
        for (n in list) {
            arr.put(JSONObject().apply {
                put("app", n.appName)
                put("title", n.title)
                put("text", n.text)
                put("time", fmt.format(Date(n.timestamp)))
            })
        }
        return if (arr.length() == 0) "Nincs rögzített értesítés." else arr.toString()
    }

    private fun parseIsoDateTime(input: String): Long? {
        val patterns = listOf("yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss")
        for (p in patterns) {
            try {
                val d = SimpleDateFormat(p, Locale.US).parse(input.trim())
                if (d != null) return d.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun toolDef(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject {
        val params = JSONObject().apply {
            put("type", "object")
            put("properties", properties)
            if (required.isNotEmpty()) put("required", JSONArray(required))
        }
        return JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", name)
                put("description", description)
                put("parameters", params)
            })
        }
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun propEnum(values: List<String>, description: String): JSONObject =
        JSONObject().put("type", "string").put("enum", JSONArray(values)).put("description", description)
}
