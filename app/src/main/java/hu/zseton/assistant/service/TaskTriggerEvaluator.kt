package hu.zseton.assistant.service

import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.tools.LocationAndPoiHelper
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Pure, deterministic evaluation rules for autonomous assistant tasks.
 */
object TaskTriggerEvaluator {

    fun isCooldownPassed(task: TaskEntity, nowMs: Long): Boolean {
        val last = task.lastTriggeredAt ?: return true
        val cooldownMs = task.cooldownMinutes.coerceAtLeast(1) * 60_000L
        return (nowMs - last) >= cooldownMs
    }

    fun shouldFireScheduleDaily(task: TaskEntity, nowMs: Long): Boolean {
        if (!task.enabled || task.triggerType != TriggerTypes.SCHEDULE_DAILY) return false
        val cfg = parseConfig(task.triggerConfigJson)
        val targetHour = cfg.optInt("hour", -1)
        val targetMin = cfg.optInt("minute", -1)
        if (targetHour !in 0..23 || targetMin !in 0..59) return false

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowHour = cal.get(Calendar.HOUR_OF_DAY)
        val nowMin = cal.get(Calendar.MINUTE)
        val diffMinutes = (nowHour * 60 + nowMin) - (targetHour * 60 + targetMin)
        if (diffMinutes !in 0..2) return false

        // Do not fire more than once on the same calendar day
        val last = task.lastTriggeredAt
        if (last != null) {
            val lastCal = Calendar.getInstance().apply { timeInMillis = last }
            if (lastCal.get(Calendar.YEAR) == cal.get(Calendar.YEAR) &&
                lastCal.get(Calendar.DAY_OF_YEAR) == cal.get(Calendar.DAY_OF_YEAR)
            ) {
                return false
            }
        }
        return true
    }

    fun shouldFireScheduleInterval(task: TaskEntity, nowMs: Long): Boolean {
        if (!task.enabled || task.triggerType != TriggerTypes.SCHEDULE_INTERVAL) return false
        val cfg = parseConfig(task.triggerConfigJson)
        val intervalMin = cfg.optInt("interval_minutes", 60).coerceAtLeast(1)
        val last = task.lastTriggeredAt ?: task.createdAt
        return (nowMs - last) >= intervalMin * 60_000L
    }

    fun shouldFireScheduleOnce(task: TaskEntity, nowMs: Long): Boolean {
        if (!task.enabled || task.triggerType != TriggerTypes.SCHEDULE_ONCE) return false
        if (task.lastTriggeredAt != null) return false
        val cfg = parseConfig(task.triggerConfigJson)
        val atMs = cfg.optLong("trigger_at_ms", -1L)
        return atMs > 0 && nowMs >= atMs
    }

    fun checkGeofence(
        task: TaskEntity,
        currentLat: Double,
        currentLon: Double,
        wasInsidePreviously: Boolean?,
        nowMs: Long
    ): Pair<Boolean, String?> {
        if (!task.enabled || task.triggerType != TriggerTypes.LOCATION_GEOFENCE) return false to null
        val cfg = parseConfig(task.triggerConfigJson)
        if (!cfg.has("latitude") || !cfg.has("longitude")) return false to null
        val targetLat = cfg.optDouble("latitude")
        val targetLon = cfg.optDouble("longitude")
        val radius = cfg.optDouble("radius_meters", 150.0).coerceAtLeast(30.0)
        val onEnter = cfg.optBoolean("on_enter", true)
        val placeName = cfg.optString("place_name", "Mentett hely")

        val dist = LocationAndPoiHelper.haversineMeters(currentLat, currentLon, targetLat, targetLon)
        val isInside = dist <= radius

        val transitioned = when {
            onEnter && isInside && (wasInsidePreviously == false || (wasInsidePreviously == null && task.lastTriggeredAt == null)) -> true
            !onEnter && !isInside && wasInsidePreviously == true -> true
            else -> false
        }
        val shouldFire = transitioned && isCooldownPassed(task, nowMs)
        val summary = if (shouldFire) {
            if (onEnter) "Megérkeztél ide: $placeName (${dist.toInt()} m)" else "Elhagytad ezt a helyet: $placeName (${dist.toInt()} m)"
        } else null
        return isInside to summary
    }

    fun matchesNotification(task: TaskEntity, notif: CapturedNotification, nowMs: Long): String? {
        if (!task.enabled || task.triggerType != TriggerTypes.NOTIFICATION) return null
        if (!isCooldownPassed(task, nowMs)) return null
        val cfg = parseConfig(task.triggerConfigJson)
        val appFilter = cfg.optString("app_contains", "").trim().lowercase(Locale.getDefault())
        val textFilter = cfg.optString("text_contains", "").trim().lowercase(Locale.getDefault())

        val appMatch = appFilter.isEmpty() ||
            notif.appName.lowercase().contains(appFilter) ||
            notif.packageName.lowercase().contains(appFilter)
        val fullText = "${notif.title} ${notif.text}".lowercase(Locale.getDefault())
        val textMatch = textFilter.isEmpty() || fullText.contains(textFilter)

        return if (appMatch && textMatch) {
            "Értesítés érkezett (${notif.appName}): ${notif.title} — ${notif.text}"
        } else null
    }

    fun matchesWifi(task: TaskEntity, currentSsid: String?, previousSsid: String?, nowMs: Long): String? {
        if (!task.enabled || task.triggerType != TriggerTypes.WIFI_CONNECTED) return null
        if (currentSsid.isNullOrBlank() || currentSsid == previousSsid) return null
        if (!isCooldownPassed(task, nowMs)) return null
        val cfg = parseConfig(task.triggerConfigJson)
        val targetSsid = cfg.optString("ssid", "").trim()
        if (targetSsid.isNotBlank() && !currentSsid.equals(targetSsid, ignoreCase = true) &&
            !currentSsid.lowercase().contains(targetSsid.lowercase())
        ) {
            return null
        }
        return "Csatlakoztál a(z) '$currentSsid' Wi-Fi hálózathoz."
    }

    fun matchesBattery(task: TaskEntity, batteryPct: Int, isCharging: Boolean, nowMs: Long): String? {
        if (!task.enabled || task.triggerType != TriggerTypes.BATTERY_LEVEL) return null
        if (batteryPct < 0 || !isCooldownPassed(task, nowMs)) return null
        val cfg = parseConfig(task.triggerConfigJson)
        val below = cfg.optInt("below_percent", -1)
        val above = cfg.optInt("above_percent", -1)
        val requireCharging = if (cfg.has("charging")) cfg.optBoolean("charging") else null

        if (requireCharging != null && requireCharging != isCharging) return null
        if (below in 1..100 && batteryPct <= below && !isCharging) {
            return "Az akkumulátor alacsony: $batteryPct% (küszöb: $below%)."
        }
        if (above in 1..100 && batteryPct >= above) {
            return "Az akkumulátor elérte a(z) $batteryPct% szintet (küszöb: $above%)."
        }
        if (below < 0 && above < 0 && requireCharging != null && requireCharging == isCharging) {
            return if (isCharging) "A készülék töltőre csatlakozott ($batteryPct%)." else "A töltő lecsatlakozott ($batteryPct%)."
        }
        return null
    }

    fun parseConfig(json: String): JSONObject {
        return try {
            if (json.isBlank()) JSONObject() else JSONObject(json)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    fun parseKeywords(cfg: JSONObject): List<String> {
        val arr = cfg.optJSONArray("keywords") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    fun describeTriggerHu(task: TaskEntity): String {
        val cfg = parseConfig(task.triggerConfigJson)
        return when (task.triggerType) {
            TriggerTypes.NEARBY_POI -> {
                val cat = cfg.optString("poi_category", "hely")
                val r = cfg.optInt("radius_meters", 250)
                "Közeli hely: $cat ($r m)"
            }
            TriggerTypes.LOCATION_GEOFENCE -> {
                val place = cfg.optString("place_name", "Helyszín")
                val r = cfg.optInt("radius_meters", 150)
                val dir = if (cfg.optBoolean("on_enter", true)) "Érkezéskor" else "Távozáskor"
                "$dir: $place ($r m)"
            }
            TriggerTypes.SCHEDULE_DAILY -> {
                val h = cfg.optInt("hour", 8)
                val m = cfg.optInt("minute", 0)
                String.format(Locale.US, "Minden nap %02d:%02d", h, m)
            }
            TriggerTypes.SCHEDULE_INTERVAL -> {
                val mins = cfg.optInt("interval_minutes", 60)
                "Minden $mins percben"
            }
            TriggerTypes.SCHEDULE_ONCE -> {
                val iso = cfg.optString("trigger_at_iso", "Egyszeri")
                "Egyszer: $iso"
            }
            TriggerTypes.NOTIFICATION -> {
                val app = cfg.optString("app_contains", "bármely app")
                val txt = cfg.optString("text_contains", "")
                if (txt.isNotBlank()) "Értesítés ($app): '$txt'" else "Értesítés: $app"
            }
            TriggerTypes.WIFI_CONNECTED -> {
                val ssid = cfg.optString("ssid", "Wi-Fi")
                "Wi-Fi csatlakozás: $ssid"
            }
            TriggerTypes.BATTERY_LEVEL -> {
                val below = cfg.optInt("below_percent", -1)
                val above = cfg.optInt("above_percent", -1)
                when {
                    below > 0 -> "Akku ≤ $below%"
                    above > 0 -> "Akku ≥ $above%"
                    else -> "Akkumulátor esemény"
                }
            }
            else -> "Automatikus figyelés"
        }
    }
}
