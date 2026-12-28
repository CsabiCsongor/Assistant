package hu.zseton.assistant.tools

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import hu.zseton.assistant.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class DeviceControlHelper(
    private val context: Context,
    private val settingsStore: SettingsStore
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun getDeviceStatus(): JSONObject {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt() else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mediaVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val mediaMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val ringVol = audio.getStreamVolume(AudioManager.STREAM_RING)
        val ringMax = audio.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1)
        val ringerMode = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "néma"
            AudioManager.RINGER_MODE_VIBRATE -> "rezgő"
            else -> "normál"
        }

        val brightness = try {
            val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            ((raw / 255.0) * 100.0).roundToInt()
        } catch (_: Exception) {
            -1
        }

        val wifiSsid = getConnectedWifiSsid()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val networkType = when {
            caps == null -> "nincs hálózat"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobilnet"
            else -> "Egyéb"
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss (EEEE)", Locale("hu", "HU"))
        return JSONObject().apply {
            put("current_time", fmt.format(Date()))
            put("battery_percent", batteryPct)
            put("is_charging", isCharging)
            put("network_type", networkType)
            put("wifi_ssid", wifiSsid ?: "")
            put("media_volume_pct", ((mediaVol * 100.0) / mediaMax).roundToInt())
            put("ring_volume_pct", ((ringVol * 100.0) / ringMax).roundToInt())
            put("ringer_mode", ringerMode)
            put("screen_brightness_pct", brightness)
            put("device_model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android_version", Build.VERSION.RELEASE)
        }
    }

    @Suppress("DEPRECATION")
    fun getConnectedWifiSsid(): String? {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return null
            val info = wm.connectionInfo ?: return null
            val raw = info.ssid ?: return null
            val clean = raw.removeSurrounding("\"")
            if (clean == "<unknown ssid>" || clean.isBlank()) null else clean
        } catch (_: Exception) {
            null
        }
    }

    fun toggleFlashlight(enabled: Boolean): String {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "Nem található zseblámpa / vaku az eszközön."
        cm.setTorchMode(cameraId, enabled)
        return if (enabled) "Zseblámpa bekapcsolva." else "Zseblámpa kikapcsolva."
    }

    fun setVolume(streamName: String, percent: Int): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (streamName.lowercase(Locale.getDefault())) {
            "ring", "csengő", "csengo" -> AudioManager.STREAM_RING
            "alarm", "ébresztő", "ebreszto" -> AudioManager.STREAM_ALARM
            "notification", "értesítés", "ertesites" -> AudioManager.STREAM_NOTIFICATION
            "call", "hívás", "hivas" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val max = audio.getStreamMaxVolume(stream)
        val target = ((percent.coerceIn(0, 100) / 100.0) * max).roundToInt().coerceIn(0, max)
        audio.setStreamVolume(stream, target, 0)
        return "Hangerő ($streamName) beállítva: ${percent.coerceIn(0, 100)}%."
    }

    fun setRingerMode(mode: String): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val target = when (mode.lowercase(Locale.getDefault())) {
            "silent", "néma", "nema" -> AudioManager.RINGER_MODE_SILENT
            "vibrate", "rezgő", "rezgo" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        if (target == AudioManager.RINGER_MODE_SILENT && !nm.isNotificationPolicyAccessGranted) {
            return "A néma/Ne zavarjanak módhoz engedélyezd a 'Ne zavarjanak hozzáférés' jogosultságot a Beállításokban!"
        }
        audio.ringerMode = target
        return "Csengési mód beállítva: $mode."
    }

    fun setBrightness(percent: Int): String {
        if (!Settings.System.canWrite(context)) {
            return "A fényerő állításához engedélyezd a 'Rendszerbeállítások módosítása' jogosultságot a Beállításokban!"
        }
        val value = ((percent.coerceIn(1, 100) / 100.0) * 255.0).roundToInt().coerceIn(1, 255)
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        return "Képernyő fényereje beállítva: ${percent.coerceIn(1, 100)}%."
    }

    fun searchContacts(query: String): JSONArray {
        val result = JSONArray()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            result.put(JSONObject().put("error", "Nincs névjegy olvasási engedély (READ_CONTACTS)."))
            return result
        }
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        } else null
        val selectionArgs = if (query.isNotBlank()) arrayOf("%$query%") else null

        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && result.length() < 25) {
                result.put(JSONObject().apply {
                    put("name", cursor.getString(nameIdx) ?: "")
                    put("phone", cursor.getString(numIdx) ?: "")
                })
            }
        }
        return result
    }

    fun makePhoneCall(phoneNumber: String): String {
        val clean = phoneNumber.trim()
        if (clean.isBlank()) return "Hiányzó telefonszám."
        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (hasCallPerm) "Hívás indítva: $clean" else "Tárcsázó megnyitva: $clean (közvetlen híváshoz engedélyezd a Telefon engedélyt)."
    }

    @Suppress("DEPRECATION")
    fun sendSms(phoneNumber: String, message: String): String {
        val clean = phoneNumber.trim()
        if (clean.isBlank() || message.isBlank()) return "Telefonszám és üzenet szükséges."
        val hasSmsPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        return if (hasSmsPerm) {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(clean, null, parts, null, null)
            "SMS elküldve ($clean): $message"
        } else {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(clean)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "SMS alkalmazás megnyitva a kitöltött üzenettel (automatikus küldéshez engedélyezd a SEND_SMS jogosultságot)."
        }
    }

    fun getCalendarEvents(daysAhead: Int = 7): JSONArray {
        val result = JSONArray()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            result.put(JSONObject().put("error", "Nincs naptár olvasási engedély (READ_CALENDAR)."))
            return result
        }
        val now = System.currentTimeMillis()
        val end = now + daysAhead.coerceIn(1, 60) * 86_400_000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        android.content.ContentUris.appendId(builder, now)
        android.content.ContentUris.appendId(builder, end)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION
        )
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("hu", "HU"))
        context.contentResolver.query(
            builder.build(),
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext() && result.length() < 30) {
                result.put(JSONObject().apply {
                    put("title", cursor.getString(0) ?: "(Cím nélkül)")
                    put("start", fmt.format(Date(cursor.getLong(1))))
                    put("end", fmt.format(Date(cursor.getLong(2))))
                    put("location", cursor.getString(3) ?: "")
                    put("description", (cursor.getString(4) ?: "").take(200))
                })
            }
        }
        return result
    }

    fun createCalendarEvent(
        title: String,
        startEpochMs: Long,
        durationMinutes: Int = 60,
        location: String = "",
        description: String = ""
    ): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Nincs naptár írási engedély (WRITE_CALENDAR)."
        }
        val calendarId = findPrimaryCalendarId() ?: return "Nem található írható naptár a készüléken."
        val endMs = startEpochMs + durationMinutes.coerceAtLeast(5) * 60_000L
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startEpochMs)
            put(CalendarContract.Events.DTEND, endMs)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.EVENT_LOCATION, location)
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("hu", "HU"))
        return if (uri != null) {
            "Naptár esemény létrehozva: '$title' (${fmt.format(Date(startEpochMs))})."
        } else {
            "Nem sikerült létrehozni a naptár eseményt."
        }
    }

    private fun findPrimaryCalendarId(): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY
        )
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            "${CalendarContract.Calendars.VISIBLE} = 1",
            null,
            null
        )?.use { c ->
            var firstId: Long? = null
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (firstId == null) firstId = id
                if (c.getInt(1) == 1) return id
            }
            return firstId
        }
        return null
    }

    fun setAlarm(hour: Int, minute: Int, message: String = "DeepSeek Asszisztens"): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return String.format(Locale.US, "Ébresztő beállítva: %02d:%02d (%s).", hour, minute, message)
    }

    fun setTimer(seconds: Int, message: String = "Időzítő"): String {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Időzítő elindítva: ${seconds} mp ($message)."
    }

    fun listInstalledApps(query: String = ""): JSONArray {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(launcherIntent, 0)
        val q = query.trim().lowercase(Locale.getDefault())
        val arr = JSONArray()
        activities.map { ri ->
            val label = ri.loadLabel(pm).toString()
            val pkg = ri.activityInfo.packageName
            label to pkg
        }
            .distinctBy { it.second }
            .filter { q.isEmpty() || it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
            .sortedBy { it.first.lowercase() }
            .take(40)
            .forEach { (label, pkg) ->
                arr.put(JSONObject().put("name", label).put("package", pkg))
            }
        return arr
    }

    fun launchApp(nameOrPackage: String): String {
        val pm = context.packageManager
        val direct = pm.getLaunchIntentForPackage(nameOrPackage.trim())
        if (direct != null) {
            direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(direct)
            return "Alkalmazás megnyitva: $nameOrPackage"
        }
        val q = nameOrPackage.trim().lowercase(Locale.getDefault())
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(launcherIntent, 0).firstOrNull { ri ->
            val label = ri.loadLabel(pm).toString().lowercase(Locale.getDefault())
            val pkg = ri.activityInfo.packageName.lowercase(Locale.getDefault())
            label == q || label.contains(q) || pkg.contains(q)
        } ?: return "Nem találtam ilyen alkalmazást: '$nameOrPackage'."

        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "Az alkalmazás nem indítható: ${match.loadLabel(pm)}."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Megnyitva: ${match.loadLabel(pm)}"
    }

    fun openUrlOrNavigation(urlOrDestination: String, isNavigation: Boolean): String {
        val uri = if (isNavigation) {
            Uri.parse("google.navigation:q=${Uri.encode(urlOrDestination)}")
        } else {
            val u = if (urlOrDestination.startsWith("http://") || urlOrDestination.startsWith("https://")) {
                urlOrDestination
            } else {
                "https://$urlOrDestination"
            }
            Uri.parse(u)
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (isNavigation) "Navigáció indítva ide: $urlOrDestination" else "Link megnyitva: $uri"
    }

    fun readClipboard(): String {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cb.primaryClip ?: return ""
        return if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(context).toString() else ""
    }

    fun writeClipboard(text: String): String {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("DeepSeek Asszisztens", text))
        return "Vágólapra másolva."
    }

    // ---- External Storage & SAF Folder Notes/Files ----

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Searches text/markdown files in the user-linked external Notes SAF folder AND (if All Files access granted)
     * common device folders like Documents, Notes, Obsidian, Download.
     */
    fun searchExternalTextNotes(query: String): List<JSONObject> {
        val found = mutableListOf<JSONObject>()
        val q = query.trim().lowercase(Locale.getDefault())

        // 1. SAF linked folder (e.g. Obsidian vault, Notes folder)
        val treeUriStr = settingsStore.current().externalNotesTreeUri
        if (treeUriStr.isNotBlank()) {
            try {
                val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr))
                if (root != null && root.exists()) {
                    scanDocumentFolder(root, q, found, depth = 0)
                }
            } catch (_: Exception) {
            }
        }

        // 2. Direct filesystem scan if MANAGE_EXTERNAL_STORAGE granted
        if (hasAllFilesAccess()) {
            val base = Environment.getExternalStorageDirectory()
            val candidateDirs = listOf("Notes", "Jegyzetek", "Obsidian", "Documents", "Download")
                .map { File(base, it) }
                .filter { it.exists() && it.isDirectory }
            for (dir in candidateDirs) {
                scanFileDir(dir, q, found, depth = 0)
                if (found.size >= 15) break
            }
        }

        return found.take(15)
    }

    private fun scanDocumentFolder(dir: DocumentFile, q: String, out: MutableList<JSONObject>, depth: Int) {
        if (depth > 2 || out.size >= 15) return
        for (doc in dir.listFiles()) {
            if (out.size >= 15) break
            if (doc.isDirectory) {
                scanDocumentFolder(doc, q, out, depth + 1)
            } else {
                val name = doc.name ?: continue
                if (!isReadableTextFile(name) || doc.length() > 200_000L) continue
                val text = try {
                    context.contentResolver.openInputStream(doc.uri)?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Exception) {
                    continue
                }
                if (q.isEmpty() || name.lowercase().contains(q) || text.lowercase().contains(q)) {
                    out.add(JSONObject().apply {
                        put("source", "külső_mappa")
                        put("title", name)
                        put("path", doc.uri.toString())
                        put("content", text.take(4000))
                    })
                }
            }
        }
    }

    private fun scanFileDir(dir: File, q: String, out: MutableList<JSONObject>, depth: Int) {
        if (depth > 2 || out.size >= 15) return
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (out.size >= 15) break
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) {
                scanFileDir(f, q, out, depth + 1)
            } else if (isReadableTextFile(f.name) && f.length() <= 200_000L) {
                val text = try {
                    f.readText()
                } catch (_: Exception) {
                    continue
                }
                if (q.isEmpty() || f.name.lowercase().contains(q) || text.lowercase().contains(q)) {
                    out.add(JSONObject().apply {
                        put("source", "tárhely_fájl")
                        put("title", f.name)
                        put("path", f.absolutePath)
                        put("content", text.take(4000))
                    })
                }
            }
        }
    }

    fun listDeviceFiles(relativePath: String = ""): JSONArray {
        val arr = JSONArray()
        if (!hasAllFilesAccess()) {
            arr.put(JSONObject().put("error", "Nincs 'Minden fájl hozzáférés' engedély (MANAGE_EXTERNAL_STORAGE)."))
            return arr
        }
        val base = Environment.getExternalStorageDirectory()
        val target = if (relativePath.isBlank()) base else File(base, relativePath.trimStart('/'))
        if (!target.exists() || !target.isDirectory) {
            arr.put(JSONObject().put("error", "A mappa nem található: ${target.absolutePath}"))
            return arr
        }
        target.listFiles()?.sortedBy { it.name.lowercase() }?.take(60)?.forEach { f ->
            arr.put(JSONObject().apply {
                put("name", f.name)
                put("is_dir", f.isDirectory)
                put("size_bytes", f.length())
                put("path", f.relativeTo(base).path)
            })
        }
        return arr
    }

    fun readDeviceFile(pathOrRelative: String): String {
        if (pathOrRelative.startsWith("content://")) {
            return context.contentResolver.openInputStream(Uri.parse(pathOrRelative))
                ?.bufferedReader()?.use { it.readText() }?.take(12_000)
                ?: "A fájl nem olvasható."
        }
        if (!hasAllFilesAccess()) {
            return "Nincs 'Minden fájl hozzáférés' engedély."
        }
        val file = if (pathOrRelative.startsWith("/")) {
            File(pathOrRelative)
        } else {
            File(Environment.getExternalStorageDirectory(), pathOrRelative)
        }
        if (!file.exists() || !file.isFile) return "A fájl nem található: ${file.absolutePath}"
        if (file.length() > 500_000L) return "A fájl túl nagy közvetlen szöveges olvasáshoz (${file.length()} bájt)."
        return file.readText().take(12_000)
    }

    fun writeDeviceFile(relativePath: String, content: String, append: Boolean = false): String {
        if (!hasAllFilesAccess()) {
            return "Nincs 'Minden fájl hozzáférés' engedély."
        }
        val file = if (relativePath.startsWith("/")) {
            File(relativePath)
        } else {
            File(Environment.getExternalStorageDirectory(), relativePath)
        }
        file.parentFile?.mkdirs()
        if (append && file.exists()) {
            file.appendText("\n$content")
        } else {
            file.writeText(content)
        }
        return "Fájl mentve: ${file.absolutePath}"
    }

    private fun isReadableTextFile(name: String): Boolean {
        val l = name.lowercase(Locale.US)
        return l.endsWith(".txt") || l.endsWith(".md") || l.endsWith(".markdown") ||
            l.endsWith(".csv") || l.endsWith(".json") || l.endsWith(".note")
    }

    // ---- Web Fetch & Lightweight Search ----

    suspend fun fetchWebpage(url: String): String = withContext(Dispatchers.IO) {
        val cleanUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val req = Request.Builder()
            .url(cleanUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) DeepSeekAssistant/1.0")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            val stripped = body
                .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            "HTTP ${resp.code}\n${stripped.take(4000)}"
        }
    }

    suspend fun webSearch(query: String): String = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val results = JSONArray()

        // Try DuckDuckGo Instant Answer API + Wikipedia HU search
        try {
            val wikiUrl = "https://hu.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=5&format=json"
            val req = Request.Builder().url(wikiUrl).header("User-Agent", "DeepSeekAssistant/1.0").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string() ?: "[]")
                    if (arr.length() >= 4) {
                        val titles = arr.getJSONArray(1)
                        val snippets = arr.getJSONArray(2)
                        val urls = arr.getJSONArray(3)
                        for (i in 0 until titles.length()) {
                            results.put(JSONObject().apply {
                                put("source", "Wikipedia HU")
                                put("title", titles.optString(i))
                                put("snippet", snippets.optString(i))
                                put("url", urls.optString(i))
                            })
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        try {
            val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder().url(ddgUrl).header("User-Agent", "DeepSeekAssistant/1.0").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    val abs = obj.optString("AbstractText")
                    if (abs.isNotBlank()) {
                        results.put(JSONObject().apply {
                            put("source", "DuckDuckGo")
                            put("title", obj.optString("Heading", query))
                            put("snippet", abs)
                            put("url", obj.optString("AbstractURL"))
                        })
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (results.length() == 0) {
            "Nem érkezett közvetlen keresési találat a '$query' kifejezésre."
        } else {
            results.toString()
        }
    }
}
