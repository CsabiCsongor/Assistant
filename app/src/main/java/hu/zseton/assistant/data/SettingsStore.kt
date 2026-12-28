package hu.zseton.assistant.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val ttsEnabled: Boolean = false,
    val dynamicIslandEnabled: Boolean = true,
    val locationPollIntervalSec: Int = 60,
    val externalNotesTreeUri: String = "",
    // Google Workspace OAuth
    val googleClientId: String = "",
    val googleEmail: String = "",
    val googleAccessToken: String = "",
    val googleRefreshToken: String = "",
    val googleTokenExpiryMs: Long = 0L
) {
    val isGoogleConnected: Boolean
        get() = googleAccessToken.isNotBlank() || googleRefreshToken.isNotBlank()
}

/**
 * Internal AI backend credentials — intentionally not exposed in the UI.
 */
object InternalAiConfig {
    const val BASE_URL = "https://api.zsetonai.hu/v1"
    const val API_KEY = "zs_live_VFpmiYq9gGnxgZejv3L7T2vgeGjAuL6b"
    const val MODEL = "deepseek-v4.1-flash-1017"
}

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("assistant_prefs_v2", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun current(): AppSettings = _settings.value

    private fun load(): AppSettings {
        return AppSettings(
            ttsEnabled = prefs.getBoolean("tts_enabled", false),
            dynamicIslandEnabled = prefs.getBoolean("dynamic_island_enabled", true),
            locationPollIntervalSec = prefs.getInt("location_poll_interval_sec", 60).coerceIn(20, 300),
            externalNotesTreeUri = prefs.getString("external_notes_tree_uri", "") ?: "",
            googleClientId = prefs.getString("google_client_id", "") ?: "",
            googleEmail = prefs.getString("google_email", "") ?: "",
            googleAccessToken = prefs.getString("google_access_token", "") ?: "",
            googleRefreshToken = prefs.getString("google_refresh_token", "") ?: "",
            googleTokenExpiryMs = prefs.getLong("google_token_expiry_ms", 0L)
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        prefs.edit()
            .putBoolean("tts_enabled", updated.ttsEnabled)
            .putBoolean("dynamic_island_enabled", updated.dynamicIslandEnabled)
            .putInt("location_poll_interval_sec", updated.locationPollIntervalSec.coerceIn(20, 300))
            .putString("external_notes_tree_uri", updated.externalNotesTreeUri)
            .putString("google_client_id", updated.googleClientId.trim())
            .putString("google_email", updated.googleEmail.trim())
            .putString("google_access_token", updated.googleAccessToken.trim())
            .putString("google_refresh_token", updated.googleRefreshToken.trim())
            .putLong("google_token_expiry_ms", updated.googleTokenExpiryMs)
            .apply()
        _settings.value = updated
    }

    fun disconnectGoogle() {
        update {
            it.copy(
                googleEmail = "",
                googleAccessToken = "",
                googleRefreshToken = "",
                googleTokenExpiryMs = 0L
            )
        }
    }
}
