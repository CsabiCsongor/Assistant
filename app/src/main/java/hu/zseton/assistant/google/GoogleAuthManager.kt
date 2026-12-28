package hu.zseton.assistant.google

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import hu.zseton.assistant.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * OAuth 2.0 Authorization Code + PKCE flow for connecting the user's Google account
 * (Gmail, Google Calendar, Google Sheets, Google Drive, Google Tasks).
 */
class GoogleAuthManager(
    private val context: Context,
    private val settingsStore: SettingsStore
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var pendingCodeVerifier: String? = null

    fun buildAuthorizeIntent(clientId: String): Intent {
        val cleanClientId = clientId.trim()
        val verifier = generateCodeVerifier()
        pendingCodeVerifier = verifier
        val challenge = generateCodeChallenge(verifier)

        val uri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", cleanClientId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .build()

        return Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun handleAuthRedirect(redirectUri: Uri): String = withContext(Dispatchers.IO) {
        val error = redirectUri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            throw IOException("Google bejelentkezés megszakadt: $error")
        }
        val code = redirectUri.getQueryParameter("code")
            ?: throw IOException("Hiányzó Google engedélyezési kód.")

        val verifier = pendingCodeVerifier
            ?: throw IOException("Lejárt bejelentkezési munkamenet. Próbáld újra!")
        val clientId = settingsStore.current().googleClientId.trim()
        if (clientId.isBlank()) throw IOException("Hiányzó Google OAuth Client ID.")

        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", REDIRECT_URI)
            .build()

        val req = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(form)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                throw IOException("Google token hiba (HTTP ${resp.code}): ${raw.take(240)}")
            }
            val obj = JSONObject(raw)
            val accessToken = obj.getString("access_token")
            val refreshToken = obj.optString("refresh_token", settingsStore.current().googleRefreshToken)
            val expiresIn = obj.optLong("expires_in", 3600L)
            val expiryMs = System.currentTimeMillis() + (expiresIn - 60L) * 1000L

            val email = fetchUserEmail(accessToken)
            settingsStore.update {
                it.copy(
                    googleAccessToken = accessToken,
                    googleRefreshToken = refreshToken,
                    googleTokenExpiryMs = expiryMs,
                    googleEmail = email
                )
            }
            pendingCodeVerifier = null
            email
        }
    }

    suspend fun getValidAccessToken(): String = withContext(Dispatchers.IO) {
        val s = settingsStore.current()
        if (s.googleAccessToken.isBlank() && s.googleRefreshToken.isBlank()) {
            throw IOException("Nincs csatlakoztatott Google fiók. Nyisd meg a Beállítások fület a Google fiók csatolásához!")
        }
        val now = System.currentTimeMillis()
        if (s.googleAccessToken.isNotBlank() && (s.googleTokenExpiryMs == 0L || now < s.googleTokenExpiryMs)) {
            return@withContext s.googleAccessToken
        }
        if (s.googleRefreshToken.isBlank() || s.googleClientId.isBlank()) {
            if (s.googleAccessToken.isNotBlank()) return@withContext s.googleAccessToken
            throw IOException("A Google munkamenet lejárt. Jelentkezz be újra a Beállításokban!")
        }

        val form = FormBody.Builder()
            .add("client_id", s.googleClientId.trim())
            .add("refresh_token", s.googleRefreshToken.trim())
            .add("grant_type", "refresh_token")
            .build()
        val req = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(form)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                throw IOException("Google token frissítési hiba (HTTP ${resp.code}). Jelentkezz be újra!")
            }
            val obj = JSONObject(raw)
            val newAccess = obj.getString("access_token")
            val expiresIn = obj.optLong("expires_in", 3600L)
            settingsStore.update {
                it.copy(
                    googleAccessToken = newAccess,
                    googleTokenExpiryMs = System.currentTimeMillis() + (expiresIn - 60L) * 1000L
                )
            }
            newAccess
        }
    }

    private fun fetchUserEmail(accessToken: String): String {
        return try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .addHeader("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    JSONObject(resp.body?.string() ?: "{}").optString("email", "Google fiók")
                } else "Google fiók"
            }
        } catch (_: Exception) {
            "Google fiók"
        }
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT_URI = "hu.zseton.assistant://oauth2redirect"
        const val SCOPES = "openid email profile " +
            "https://www.googleapis.com/auth/gmail.modify " +
            "https://www.googleapis.com/auth/calendar " +
            "https://www.googleapis.com/auth/spreadsheets " +
            "https://www.googleapis.com/auth/drive.readonly " +
            "https://www.googleapis.com/auth/tasks"
    }
}
