package hu.zseton.assistant

import hu.zseton.assistant.data.NoteEntity
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.service.CapturedNotification
import hu.zseton.assistant.service.TaskTriggerEvaluator
import hu.zseton.assistant.tools.LocationAndPoiHelper
import hu.zseton.assistant.tools.PhoneNotesHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AssistantCoreUnitTest {

    @Test
    fun haversineDistance_isAccurate() {
        val dist = LocationAndPoiHelper.haversineMeters(47.4979, 19.0540, 47.5105, 19.0569)
        assertTrue("Expected ~1400m, got $dist", dist in 1300.0..1550.0)
        assertEquals(0.0, LocationAndPoiHelper.haversineMeters(47.5, 19.0, 47.5, 19.0), 0.01)
    }

    @Test
    fun overpassQuery_mapsHungarianPoiCorrectly() {
        val q = LocationAndPoiHelper.buildOverpassQuery(
            lat = 47.4979,
            lon = 19.0402,
            categoryOrQuery = "kisbolt",
            radiusMeters = 250,
            extraKeywords = listOf("Spar", "Coop")
        )
        assertTrue(q.contains("convenience|supermarket"))
        assertTrue(q.contains("around:250,47.4979,19.0402"))
        assertTrue(q.contains("Spar|Coop"))
    }

    @Test
    fun taskCooldown_isRespected() {
        val now = 1_700_000_000_000L
        val task = TaskEntity(
            id = 1,
            title = "Pólus értesítés",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.LOCATION_GEOFENCE,
            actionPrompt = "Küldj értesítést",
            cooldownMinutes = 60,
            lastTriggeredAt = now - 30 * 60_000L
        )
        assertFalse(TaskTriggerEvaluator.isCooldownPassed(task, now))
        assertTrue(TaskTriggerEvaluator.isCooldownPassed(task, now + 31 * 60_000L))
    }

    @Test
    fun geofenceEnterTrigger_firesOnlyWhenEnteringAndEnabled() {
        val now = 1_700_000_000_000L
        val cfg = JSONObject()
            .put("place_name", "Pólus Center")
            .put("latitude", 47.5513)
            .put("longitude", 19.1419)
            .put("radius_meters", 350)
            .put("on_enter", true)
            .toString()

        val enabledTask = TaskEntity(
            id = 2,
            title = "Pólus közelében",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.LOCATION_GEOFENCE,
            triggerConfigJson = cfg,
            actionPrompt = "Küldj értesítést"
        )

        val (insideOut, msgOut) = TaskTriggerEvaluator.checkGeofence(enabledTask, 47.5000, 19.0500, null, now)
        assertFalse(insideOut)
        assertNull(msgOut)

        val (insideNow, msgIn) = TaskTriggerEvaluator.checkGeofence(enabledTask, 47.5515, 19.1420, false, now)
        assertTrue(insideNow)
        assertNotNull(msgIn)
        assertTrue(msgIn!!.contains("Pólus Center"))

        val disabledTask = enabledTask.copy(enabled = false)
        val (_, msgDisabled) = TaskTriggerEvaluator.checkGeofence(disabledTask, 47.5515, 19.1420, false, now)
        assertNull(msgDisabled)
    }

    @Test
    fun dailyScheduleTrigger_firesOncePerDay() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
        }
        val cfg = JSONObject().put("hour", 8).put("minute", 0).toString()
        val task = TaskEntity(
            id = 3,
            title = "Reggeli összefoglaló",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.SCHEDULE_DAILY,
            triggerConfigJson = cfg,
            actionPrompt = "Naptár + Gmail"
        )
        assertTrue(TaskTriggerEvaluator.shouldFireScheduleDaily(task, cal.timeInMillis))
        val alreadyRanToday = task.copy(lastTriggeredAt = cal.timeInMillis - 60_000L)
        assertFalse(TaskTriggerEvaluator.shouldFireScheduleDaily(alreadyRanToday, cal.timeInMillis))
    }

    @Test
    fun notificationAndWifiTriggers_matchCorrectly() {
        val now = 1_700_000_000_000L
        val notifTask = TaskEntity(
            id = 4,
            title = "Sürgős üzenet",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.NOTIFICATION,
            triggerConfigJson = JSONObject().put("app_contains", "Messenger").put("text_contains", "sürgős").toString(),
            actionPrompt = "Olvasd fel"
        )
        val matching = CapturedNotification("com.facebook.orca", "Messenger", "Anna", "Ez nagyon sürgős!", now)
        val nonMatching = CapturedNotification("com.facebook.orca", "Messenger", "Anna", "Szia!", now)
        assertNotNull(TaskTriggerEvaluator.matchesNotification(notifTask, matching, now))
        assertNull(TaskTriggerEvaluator.matchesNotification(notifTask, nonMatching, now))

        val wifiTask = TaskEntity(
            id = 5,
            title = "Otthoni Wi-Fi",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.WIFI_CONNECTED,
            triggerConfigJson = JSONObject().put("ssid", "Otthon5G").toString(),
            actionPrompt = "Üdvözölj"
        )
        assertNotNull(TaskTriggerEvaluator.matchesWifi(wifiTask, "Otthon5G", "WorkWifi", now))
        assertNull(TaskTriggerEvaluator.matchesWifi(wifiTask, "Otthon5G", "Otthon5G", now))
    }

    @Test
    fun phoneNotesFuzzySearch_matchesSpacedAndUnaccentedHungarianQueries() {
        val notes = listOf(
            NoteEntity(id = 1, title = "Bevásárlólista", content = "Tej, kenyér, tojás", tags = "com.miui.notes"),
            NoteEntity(id = 2, title = "Munka teendők", content = "Email válasz", tags = "com.miui.notes")
        )
        val matchedSpaced = PhoneNotesHelper.filterNotesFuzzy(notes, "bevásárló lista")
        assertEquals(1, matchedSpaced.size)
        assertEquals("Bevásárlólista", matchedSpaced.first().title)

        val matchedAscii = PhoneNotesHelper.filterNotesFuzzy(notes, "bevasarlo")
        assertEquals(1, matchedAscii.size)
    }

    @Test
    fun scheduleDailyAndOnce_alarmTimeComputation_isInFuture() {
        val now = 1_700_000_000_000L
        val onceCfg = JSONObject().put("trigger_at_ms", now + 60_000L).toString()
        val onceTask = TaskEntity(
            id = 10,
            title = "Időzített",
            description = "",
            enabled = true,
            triggerType = TriggerTypes.SCHEDULE_ONCE,
            triggerConfigJson = onceCfg,
            actionPrompt = "Teszt"
        )
        val next = hu.zseton.assistant.service.TaskAlarmScheduler.computeNextTriggerMs(onceTask, now)
        assertEquals(now + 60_000L, next)
    }

    @Test
    fun inventoryJsonParser_extractsItemsAndStatuses() {
        val raw = """
            ```json
            [
              {"name": "Rizs", "location": "Spájz", "quantity": "kb. 1,5 kg", "status": "eleg"},
              {"name": "Tusfürdő", "location": "Tisztálkodás", "quantity": "kevés maradt", "status": "keves"},
              {"name": "Fogkrém", "location": "Tisztálkodás", "quantity": "üres", "status": "elfogyott"}
            ]
            ```
        """.trimIndent()
        val parsed = hu.zseton.assistant.ai.AssistantAgent.parseInventoryJson(raw)
        assertEquals(3, parsed.size)
        assertEquals("Rizs", parsed[0].name)
        assertEquals("Spájz", parsed[0].location)
        assertEquals("eleg", parsed[0].status)
        assertEquals("Tisztálkodás", parsed[1].location)
        assertEquals("keves", parsed[1].status)
        assertEquals("elfogyott", parsed[2].status)
    }
}
