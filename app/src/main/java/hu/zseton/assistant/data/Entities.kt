package hu.zseton.assistant.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val tags: String = "",
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

object TriggerTypes {
    const val NEARBY_POI = "NEARBY_POI"               // e.g. near grocery store / pharmacy / cafe
    const val LOCATION_GEOFENCE = "LOCATION_GEOFENCE" // e.g. arrive at / leave Home or Work
    const val SCHEDULE_DAILY = "SCHEDULE_DAILY"       // daily at HH:MM
    const val SCHEDULE_INTERVAL = "SCHEDULE_INTERVAL" // every N minutes
    const val SCHEDULE_ONCE = "SCHEDULE_ONCE"         // once at epoch ms
    const val NOTIFICATION = "NOTIFICATION"           // incoming notification matching app/text
    const val WIFI_CONNECTED = "WIFI_CONNECTED"       // connected to specific Wi-Fi SSID
    const val BATTERY_LEVEL = "BATTERY_LEVEL"         // battery below/above threshold or charging
}

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val description: String,
    val enabled: Boolean = true,
    val triggerType: String = TriggerTypes.LOCATION_GEOFENCE,
    val triggerConfigJson: String = "{}",
    val actionPrompt: String,
    val cooldownMinutes: Int = 60,
    val notifyUser: Boolean = true,
    val speakAloud: Boolean = false,
    val lastTriggeredAt: Long? = null,
    val lastResult: String? = null,
    val triggerCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // "user", "assistant", "task_event"
    val content: String,
    val reasoning: String? = null,
    val toolCallsSummary: String? = null, // JSON array of ToolTrace
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val address: String = "",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int = 150,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "task_logs")
data class TaskLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val taskTitle: String,
    val triggerSummary: String,
    val responseText: String,
    val success: Boolean = true,
    val timestamp: Long = System.currentTimeMillis()
)

data class ToolTrace(
    val toolName: String,
    val argumentsSummary: String,
    val resultSummary: String,
    val success: Boolean
)

object InventoryStatus {
    const val ENOUGH = "eleg"
    const val LOW = "keves"
    const val OUT = "elfogyott"
}

@Entity(tableName = "inventory_items")
data class InventoryItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val location: String, // e.g. "Spájz", "Hűtő", "Tisztálkodás", "Tisztítószerek", "Egyéb"
    val name: String,
    val quantity: String = "",
    val status: String = InventoryStatus.ENOUGH, // "eleg", "keves", "elfogyott"
    val updatedAt: Long = System.currentTimeMillis()
)
