package hu.zseton.assistant

import android.app.Application
import hu.zseton.assistant.ai.AssistantAgent
import hu.zseton.assistant.ai.AssistantAiClient
import hu.zseton.assistant.data.AppDatabase
import hu.zseton.assistant.data.SettingsStore
import hu.zseton.assistant.google.GoogleAuthManager
import hu.zseton.assistant.google.GoogleWorkspaceClient
import hu.zseton.assistant.service.AssistantMonitorService
import hu.zseton.assistant.tools.DeviceControlHelper
import hu.zseton.assistant.tools.LocationAndPoiHelper
import hu.zseton.assistant.tools.NotificationHelper
import hu.zseton.assistant.tools.PhoneNotesHelper
import hu.zseton.assistant.tools.ToolRegistry
import hu.zseton.assistant.tools.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Application) {
    val settingsStore = SettingsStore(context)
    val db = AppDatabase.getInstance(context)
    val aiClient = AssistantAiClient()
    val locationHelper = LocationAndPoiHelper(context)
    val deviceHelper = DeviceControlHelper(context, settingsStore)
    val phoneNotesHelper = PhoneNotesHelper(context, db, deviceHelper)
    val googleAuth = GoogleAuthManager(context, settingsStore)
    val googleClient = GoogleWorkspaceClient(googleAuth)
    val ttsManager = TtsManager(context)

    val toolRegistry = ToolRegistry(
        context = context,
        db = db,
        settingsStore = settingsStore,
        locationHelper = locationHelper,
        deviceHelper = deviceHelper,
        phoneNotesHelper = phoneNotesHelper,
        googleClient = googleClient,
        ttsManager = ttsManager
    )

    val agent = AssistantAgent(
        context = context,
        db = db,
        settingsStore = settingsStore,
        client = aiClient,
        toolRegistry = toolRegistry,
        ttsManager = ttsManager
    )
}

class AssistantApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        container = AppContainer(this)
        appScope.launch {
            AssistantMonitorService.syncWithTasks(this@AssistantApplication)
        }
    }
}
