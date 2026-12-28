package hu.zseton.assistant.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.data.AppSettings
import hu.zseton.assistant.data.InventoryItemEntity
import hu.zseton.assistant.data.InventoryStatus
import hu.zseton.assistant.data.NoteEntity
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.service.AssistantMonitorService
import hu.zseton.assistant.tools.ImageUtils
import hu.zseton.assistant.tools.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AssistantApplication
    val container = app.container

    val settings: StateFlow<AppSettings> = container.settingsStore.settings
    val monitorStatus = AssistantMonitorService.status

    val messages = container.db.chatDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tasks = container.db.taskDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val taskLogs = container.db.taskLogDao().observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val inventoryItems = container.db.inventoryDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isThinking = MutableStateFlow(false)
    val isThinking: StateFlow<Boolean> = _isThinking.asStateFlow()

    private val _isCreatingTask = MutableStateFlow(false)
    val isCreatingTask: StateFlow<Boolean> = _isCreatingTask.asStateFlow()

    private val _isAnalyzingPhoto = MutableStateFlow(false)
    val isAnalyzingPhoto: StateFlow<Boolean> = _isAnalyzingPhoto.asStateFlow()

    private val _pendingDetectedItems = MutableStateFlow<List<InventoryItemEntity>?>(null)
    val pendingDetectedItems: StateFlow<List<InventoryItemEntity>?> = _pendingDetectedItems.asStateFlow()

    private val _statusText = MutableStateFlow("")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    // ---- CHAT ----

    fun sendChatMessage(text: String) {
        val clean = text.trim()
        if (clean.isBlank() || _isThinking.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isThinking.value = true
            _statusText.value = "Gondolkodom..."
            try {
                container.agent.handleUserMessage(clean) { status ->
                    _statusText.value = status
                }
            } finally {
                _isThinking.value = false
                _statusText.value = ""
            }
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.chatDao().clearAll()
        }
    }

    fun sendChatPhoto(uri: Uri, caption: String = "") {
        if (_isThinking.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isThinking.value = true
            _statusText.value = "Kép előkészítése..."
            try {
                val dataUrl = ImageUtils.uriToBase64DataUrl(app, uri)
                if (dataUrl == null) {
                    _snackbarMessage.value = "Nem sikerült beolvasni a képet."
                    return@launch
                }
                container.agent.handleUserPhotoMessage(caption, dataUrl) { s ->
                    _statusText.value = s
                }
            } finally {
                _isThinking.value = false
                _statusText.value = ""
            }
        }
    }

    // ---- HOME INVENTORY (PHOTO VISION) ----

    fun analyzeInventoryPhotoUri(uri: Uri) {
        if (_isAnalyzingPhoto.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isAnalyzingPhoto.value = true
            try {
                val dataUrl = ImageUtils.uriToBase64DataUrl(app, uri)
                if (dataUrl == null) {
                    _snackbarMessage.value = "Nem sikerült beolvasni a fotót."
                    return@launch
                }
                val (detected, error) = container.agent.detectInventoryFromPhoto(dataUrl)
                if (error != null) {
                    _snackbarMessage.value = error
                } else {
                    _pendingDetectedItems.value = detected
                }
            } finally {
                _isAnalyzingPhoto.value = false
            }
        }
    }

    fun confirmPendingInventoryItems(items: List<InventoryItemEntity>) {
        _pendingDetectedItems.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val msg = container.agent.saveConfirmedInventoryItems(items)
            _snackbarMessage.value = msg
        }
    }

    fun dismissPendingInventoryItems() {
        _pendingDetectedItems.value = null
    }

    fun cycleInventoryStatus(item: InventoryItemEntity) {
        val next = when (item.status) {
            InventoryStatus.ENOUGH -> InventoryStatus.LOW
            InventoryStatus.LOW -> InventoryStatus.OUT
            else -> InventoryStatus.ENOUGH
        }
        viewModelScope.launch(Dispatchers.IO) {
            container.db.inventoryDao().update(item.copy(status = next, updatedAt = System.currentTimeMillis()))
        }
    }

    fun addManualInventoryItem(location: String, name: String, quantity: String, status: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.inventoryDao().insert(
                InventoryItemEntity(
                    location = location,
                    name = name.trim(),
                    quantity = quantity.trim(),
                    status = status,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteInventoryItem(item: InventoryItemEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.inventoryDao().deleteById(item.id)
        }
    }

    fun updateInventoryItem(item: InventoryItemEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.inventoryDao().update(item.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    /**
     * Decrements or increments the first integer in an item's quantity string (e.g. "4 db" -> "3 db").
     * If quantity reaches 0, marks item as OUT ("elfogyott").
     */
    fun stepInventoryQuantity(item: InventoryItemEntity, delta: Int) {
        val regex = Regex("(\\d+)")
        val match = regex.find(item.quantity)
        val newQty: String
        val newStatus: String
        if (match != null) {
            val current = match.groupValues[1].toIntOrNull() ?: 1
            val next = (current + delta).coerceAtLeast(0)
            newQty = item.quantity.replaceRange(match.range, next.toString())
            newStatus = when {
                next == 0 -> InventoryStatus.OUT
                next == 1 && current > 1 -> InventoryStatus.LOW
                next > 0 && item.status == InventoryStatus.OUT -> InventoryStatus.ENOUGH
                else -> item.status
            }
        } else {
            val next = (1 + delta).coerceAtLeast(0)
            newQty = "$next db"
            newStatus = if (next == 0) InventoryStatus.OUT else item.status
        }
        viewModelScope.launch(Dispatchers.IO) {
            container.db.inventoryDao().update(
                item.copy(quantity = newQty, status = newStatus, updatedAt = System.currentTimeMillis())
            )
        }
    }

    fun stopSpeaking() {
        container.ttsManager.stop()
    }

    // ---- PROMPT-DRIVEN TASKS ----

    fun addTaskFromPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isBlank() || _isCreatingTask.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isCreatingTask.value = true
            try {
                val (_, msg) = container.agent.createTaskFromPrompt(clean)
                _snackbarMessage.value = msg
            } finally {
                _isCreatingTask.value = false
            }
        }
    }

    fun toggleTask(task: TaskEntity, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.taskDao().setEnabled(task.id, enabled)
            AssistantMonitorService.resetTaskState(task.id)
            if (!enabled) hu.zseton.assistant.service.TaskAlarmScheduler.cancelTask(app, task.id)
            AssistantMonitorService.syncWithTasks(app)
            _snackbarMessage.value = if (enabled) "Aktív: ${task.title}" else "Szüneteltetve: ${task.title}"
        }
    }

    fun deleteTask(task: TaskEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            hu.zseton.assistant.service.TaskAlarmScheduler.cancelTask(app, task.id)
            container.db.taskDao().deleteById(task.id)
            AssistantMonitorService.syncWithTasks(app)
        }
    }

    fun syncMonitorService() {
        viewModelScope.launch(Dispatchers.IO) {
            AssistantMonitorService.syncWithTasks(app)
        }
    }

    fun clearTaskLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.taskLogDao().clearAll()
        }
    }

    // ---- SHARED NOTES FROM PHONE NOTES APP ----

    fun importSharedTextAsNote(subject: String?, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val title = subject?.takeIf { it.isNotBlank() }
                ?: text.lines().firstOrNull()?.take(48)?.ifBlank { "Megosztott jegyzet" }
                ?: "Megosztott jegyzet"
            container.db.noteDao().insert(
                NoteEntity(
                    title = title,
                    content = text,
                    tags = "telefon_jegyzetek"
                )
            )
            _snackbarMessage.value = "Jegyzet szinkronizálva: $title"
        }
    }

    // ---- GOOGLE WORKSPACE OAUTH ----

    fun buildGoogleSignInIntent(clientId: String): Intent {
        container.settingsStore.update { it.copy(googleClientId = clientId.trim()) }
        return container.googleAuth.buildAuthorizeIntent(clientId.trim())
    }

    fun handleGoogleRedirect(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val email = container.googleAuth.handleAuthRedirect(uri)
                _snackbarMessage.value = "Google fiók csatlakoztatva: $email"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "Sikertelen Google bejelentkezés."
            }
        }
    }

    fun disconnectGoogle() {
        container.settingsStore.disconnectGoogle()
        _snackbarMessage.value = "Google fiók leválasztva."
    }

    // ---- INTERACTIVE NOTIFICATION & DYNAMIC ISLAND TEST ----

    fun testInteractiveNotificationAndIsland(): Boolean {
        if (!android.provider.Settings.canDrawOverlays(app)) {
            _snackbarMessage.value = "Engedélyezd a 'Megjelenítés más alkalmazások felett' jogosultságot a Dynamic Islandhez!"
            return false
        }
        NotificationHelper.showInteractiveAlert(
            context = app,
            title = "Asszisztens",
            message = "Dynamic Island és interaktív értesítés aktív.",
            showIsland = true
        )
        return true
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        container.settingsStore.update(transform)
    }
}
