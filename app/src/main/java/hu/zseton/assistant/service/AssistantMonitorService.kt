package hu.zseton.assistant.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TriggerTypes
import hu.zseton.assistant.tools.LocationAndPoiHelper
import hu.zseton.assistant.tools.NearbyPlace
import hu.zseton.assistant.tools.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class MonitorStatus(
    val running: Boolean = false,
    val activeTaskCount: Int = 0,
    val lastCheckAt: Long? = null,
    val lastLocationSummary: String = "",
    val lastEventSummary: String = ""
)

class AssistantMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorLoopJob: Job? = null
    private var notifCollectorJob: Job? = null

    private val geofenceState = ConcurrentHashMap<Long, Boolean>()
    private val executingTasks = ConcurrentHashMap.newKeySet<Long>()

    init {
        activeInstance = this
    }

    // Cache Overpass POI results per task to avoid redundant API hits when user hasn't moved
    private data class PoiCacheEntry(
        val lat: Double,
        val lon: Double,
        val timestamp: Long,
        val places: List<NearbyPlace>
    )
    private val poiCache = ConcurrentHashMap<Long, PoiCacheEntry>()

    @Volatile
    private var lastKnownLocation: Location? = null
    @Volatile
    private var lastReactiveEvalMs: Long = 0L
    @Volatile
    private var lastWifiSsid: String? = null
    private var locationListenerRegistered = false

    private val locationListener = LocationListener { loc ->
        lastKnownLocation = loc
        val now = System.currentTimeMillis()
        if (now - lastReactiveEvalMs >= 3_000L) {
            lastReactiveEvalMs = now
            scope.launch {
                try {
                    evaluateLocationTasksNow(loc.latitude, loc.longitude)
                } catch (_: Exception) {
                }
            }
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                    scope.launch { evaluateWifiTasks() }
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    scope.launch { evaluateBatteryTasks(pct, charging) }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundSafe("Háttérfigyelő indul...")
        registerReceivers()
        startNotificationCollector()
        startMonitoringLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafe("Aktív feladatok figyelése...")
        registerLocationUpdatesIfPermitted()
        scope.launch { runMonitoringTick() }
        return START_STICKY
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        unregisterReceivers()
        unregisterLocationUpdates()
        monitorLoopJob?.cancel()
        notifCollectorJob?.cancel()
        scope.cancel()
        _status.value = _status.value.copy(running = false)
        super.onDestroy()
    }

    private fun startForegroundSafe(statusText: String) {
        val notification = NotificationHelper.buildMonitorNotification(this, statusText)
        val app = application as AssistantApplication
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (app.container.locationHelper.hasLocationPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            startForeground(NotificationHelper.MONITOR_NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NotificationHelper.MONITOR_NOTIFICATION_ID, notification)
        }
    }

    private fun registerReceivers() {
        val filter = IntentFilter().apply {
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(systemReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(systemReceiver, filter)
        }
        registerLocationUpdatesIfPermitted()
    }

    private fun unregisterReceivers() {
        try {
            unregisterReceiver(systemReceiver)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationUpdatesIfPermitted() {
        if (locationListenerRegistered) return
        val app = application as AssistantApplication
        if (!app.container.locationHelper.hasLocationPermission()) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 4_000L, 15f, locationListener, mainLooper)
                locationListenerRegistered = true
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 8_000L, 25f, locationListener, mainLooper)
                locationListenerRegistered = true
            }
            if (lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 3_000L, 10f, locationListener, mainLooper)
                locationListenerRegistered = true
            }
        } catch (_: Exception) {
        }
    }

    private fun unregisterLocationUpdates() {
        if (!locationListenerRegistered) return
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.removeUpdates(locationListener)
        } catch (_: Exception) {
        }
        locationListenerRegistered = false
    }

    private fun startNotificationCollector() {
        notifCollectorJob?.cancel()
        notifCollectorJob = scope.launch {
            AssistantNotificationListener.events.collect { notif ->
                val app = application as AssistantApplication
                val tasks = app.container.db.taskDao().getEnabled()
                    .filter { it.triggerType == TriggerTypes.NOTIFICATION }
                val now = System.currentTimeMillis()
                for (task in tasks) {
                    val triggerMsg = TaskTriggerEvaluator.matchesNotification(task, notif, now)
                    if (triggerMsg != null) {
                        triggerTask(task, triggerMsg)
                    }
                }
            }
        }
    }

    private fun startMonitoringLoop() {
        monitorLoopJob?.cancel()
        monitorLoopJob = scope.launch {
            while (isActive) {
                try {
                    runMonitoringTick()
                } catch (_: Exception) {
                }
                val app = application as AssistantApplication
                val intervalSec = app.container.settingsStore.current().locationPollIntervalSec.coerceIn(5, 120)
                delay(intervalSec * 1000L)
            }
        }
    }

    private suspend fun runMonitoringTick() {
        val app = application as AssistantApplication
        val enabledTasks = app.container.db.taskDao().getEnabled()
        val backgroundTasks = enabledTasks.filter { it.triggerType != TriggerTypes.MANUAL }

        if (backgroundTasks.isEmpty()) {
            _status.value = _status.value.copy(
                running = false,
                activeTaskCount = 0,
                lastCheckAt = System.currentTimeMillis()
            )
            stopSelf()
            return
        }

        registerLocationUpdatesIfPermitted()
        val now = System.currentTimeMillis()
        val statusText = "${backgroundTasks.size} aktív feladat figyelése"
        startForegroundSafe(statusText)

        // 1. Schedule triggers
        for (task in backgroundTasks) {
            when (task.triggerType) {
                TriggerTypes.SCHEDULE_DAILY -> {
                    if (TaskTriggerEvaluator.shouldFireScheduleDaily(task, now)) {
                        triggerTask(task, "Napi időzítés elérkezett.")
                    }
                }
                TriggerTypes.SCHEDULE_INTERVAL -> {
                    if (TaskTriggerEvaluator.shouldFireScheduleInterval(task, now)) {
                        triggerTask(task, "Időközi időzítés elérkezett.")
                    }
                }
                TriggerTypes.SCHEDULE_ONCE -> {
                    if (TaskTriggerEvaluator.shouldFireScheduleOnce(task, now)) {
                        triggerTask(task, "Egyszeri időzített időpont elérkezett.")
                        app.container.db.taskDao().setEnabled(task.id, false)
                    }
                }
            }
        }

        // 2. Location & Nearby POI triggers
        val locationTasks = backgroundTasks.filter {
            it.triggerType == TriggerTypes.LOCATION_GEOFENCE || it.triggerType == TriggerTypes.NEARBY_POI
        }
        var locSummary = _status.value.lastLocationSummary
        if (locationTasks.isNotEmpty() && app.container.locationHelper.hasLocationPermission()) {
            val fresh = lastKnownLocation?.let {
                if (now - it.time < 20_000L) it else null
            }
            val geo = if (fresh != null) {
                hu.zseton.assistant.tools.GeoPoint(fresh.latitude, fresh.longitude, fresh.accuracy, fresh.provider ?: "")
            } else {
                app.container.locationHelper.getBestCurrentLocation()
            }

            if (geo != null) {
                locSummary = String.format(java.util.Locale.US, "%.5f, %.5f", geo.latitude, geo.longitude)
                evaluateLocationTasksNow(geo.latitude, geo.longitude)
            }
        }

        // 3. Wi-Fi check
        evaluateWifiTasks()

        _status.value = _status.value.copy(
            running = true,
            activeTaskCount = backgroundTasks.size,
            lastCheckAt = now,
            lastLocationSummary = locSummary
        )
    }

    private suspend fun evaluateLocationTasksNow(lat: Double, lon: Double) {
        val app = application as AssistantApplication
        val now = System.currentTimeMillis()
        val locationTasks = app.container.db.taskDao().getEnabled().filter {
            it.triggerType == TriggerTypes.LOCATION_GEOFENCE || it.triggerType == TriggerTypes.NEARBY_POI
        }
        if (locationTasks.isEmpty()) return

        _status.value = _status.value.copy(
            lastCheckAt = now,
            lastLocationSummary = String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon)
        )

        for (task in locationTasks) {
            when (task.triggerType) {
                TriggerTypes.LOCATION_GEOFENCE -> {
                    val prev = geofenceState[task.id]
                    val (insideNow, summary) = TaskTriggerEvaluator.checkGeofence(
                        task, lat, lon, prev, now
                    )
                    geofenceState[task.id] = insideNow
                    if (summary != null) {
                        triggerTask(task, summary)
                    }
                }
                TriggerTypes.NEARBY_POI -> {
                    evaluateNearbyPoiTask(task, lat, lon, now)
                }
            }
        }
    }

    private suspend fun evaluateNearbyPoiTask(task: TaskEntity, lat: Double, lon: Double, now: Long) {
        if (!TaskTriggerEvaluator.isCooldownPassed(task, now)) return
        val app = application as AssistantApplication
        val cfg = TaskTriggerEvaluator.parseConfig(task.triggerConfigJson)
        val category = cfg.optString("poi_category", "kisbolt")
        val radius = cfg.optInt("radius_meters", 250).coerceIn(50, 2000)
        val keywords = TaskTriggerEvaluator.parseKeywords(cfg)

        val cached = poiCache[task.id]
        val shouldQuery = cached == null ||
            (now - cached.timestamp) > 10 * 60_000L ||
            LocationAndPoiHelper.haversineMeters(lat, lon, cached.lat, cached.lon) > 120.0

        val places = if (shouldQuery) {
            // Query slightly wider area (radius + 300m) for caching efficiency
            val fetched = app.container.locationHelper.searchNearbyPlaces(
                lat = lat,
                lon = lon,
                categoryOrQuery = category,
                radiusMeters = (radius + 300).coerceAtMost(2000),
                extraKeywords = keywords
            )
            poiCache[task.id] = PoiCacheEntry(lat, lon, now, fetched)
            fetched
        } else {
            cached!!.places
        }

        // Recompute live exact distance from current GPS to each cached POI
        val nearest = places
            .map { p -> p to LocationAndPoiHelper.haversineMeters(lat, lon, p.latitude, p.longitude).toInt() }
            .filter { (_, d) -> d <= radius }
            .minByOrNull { (_, d) -> d }

        if (nearest != null) {
            val (place, dist) = nearest
            val addrPart = if (place.address.isNotBlank()) " (${place.address})" else ""
            val summary = "Közeli ${place.category}: '${place.name}' — ${dist} méterre innen$addrPart"
            triggerTask(task, summary)
        }
    }

    private suspend fun evaluateWifiTasks() {
        val app = application as AssistantApplication
        val ssid = app.container.deviceHelper.getConnectedWifiSsid()
        val prev = lastWifiSsid
        lastWifiSsid = ssid
        if (ssid.isNullOrBlank() || ssid == prev) return

        val tasks = app.container.db.taskDao().getEnabled()
            .filter { it.triggerType == TriggerTypes.WIFI_CONNECTED }
        val now = System.currentTimeMillis()
        for (task in tasks) {
            val msg = TaskTriggerEvaluator.matchesWifi(task, ssid, prev, now)
            if (msg != null) triggerTask(task, msg)
        }
    }

    private suspend fun evaluateBatteryTasks(pct: Int, charging: Boolean) {
        val app = application as AssistantApplication
        val tasks = app.container.db.taskDao().getEnabled()
            .filter { it.triggerType == TriggerTypes.BATTERY_LEVEL }
        val now = System.currentTimeMillis()
        for (task in tasks) {
            val msg = TaskTriggerEvaluator.matchesBattery(task, pct, charging, now)
            if (msg != null) triggerTask(task, msg)
        }
    }

    private fun triggerTask(task: TaskEntity, triggerContext: String) {
        if (!executingTasks.add(task.id)) return
        _status.value = _status.value.copy(lastEventSummary = "${task.title}: $triggerContext")
        // Instant Dynamic Island feedback the moment the trigger fires (before AI finishes)
        DynamicIslandOverlay.show(
            context = this,
            title = task.title,
            message = "$triggerContext — feldolgozás...",
            taskId = task.id,
            expandedInitially = false,
            autoHideMs = 45_000L
        )
        scope.launch {
            try {
                val app = application as AssistantApplication
                app.container.agent.executeAutonomousTask(task, triggerContext)
            } catch (_: Exception) {
            } finally {
                executingTasks.remove(task.id)
            }
        }
    }

    fun clearTaskState(taskId: Long) {
        geofenceState.remove(taskId)
        poiCache.remove(taskId)
    }

    companion object {
        @Volatile
        private var activeInstance: AssistantMonitorService? = null

        fun resetTaskState(taskId: Long) {
            activeInstance?.clearTaskState(taskId)
        }

        const val ACTION_START = "hu.zseton.assistant.ACTION_START_MONITOR"
        const val ACTION_STOP = "hu.zseton.assistant.ACTION_STOP_MONITOR"

        private val _status = MutableStateFlow(MonitorStatus())
        val status: StateFlow<MonitorStatus> = _status.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, AssistantMonitorService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AssistantMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        suspend fun syncWithTasks(context: Context) {
            TaskAlarmScheduler.scheduleAll(context)
            val app = context.applicationContext as AssistantApplication
            val enabledBg = app.container.db.taskDao().getEnabled()
                .count { it.triggerType != TriggerTypes.MANUAL }
            if (enabledBg > 0) {
                start(context)
            } else {
                stop(context)
            }
        }
    }
}
