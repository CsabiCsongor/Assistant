package hu.zseton.assistant.google

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class GoogleWorkspaceClient(private val auth: GoogleAuthManager) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun authorizedRequest(
        url: String,
        method: String = "GET",
        bodyJson: String? = null
    ): String = withContext(Dispatchers.IO) {
        val token = auth.getValidAccessToken()
        val builder = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
        when (method.uppercase(Locale.US)) {
            "GET" -> builder.get()
            "POST" -> builder.post((bodyJson ?: "{}").toRequestBody(jsonType))
            "PUT" -> builder.put((bodyJson ?: "{}").toRequestBody(jsonType))
            "DELETE" -> builder.delete()
        }
        httpClient.newCall(builder.build()).execute().use { resp ->
            val raw = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                throw IOException("Google API hiba (HTTP ${resp.code}): ${raw.take(260)}")
            }
            raw
        }
    }

    // ---- GMAIL ----

    suspend fun gmailSearch(query: String, maxResults: Int = 10): String {
        val q = URLEncoder.encode(query.ifBlank { "in:inbox" }, "UTF-8")
        val limit = maxResults.coerceIn(1, 20)
        val listRaw = authorizedRequest(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages?q=$q&maxResults=$limit"
        )
        val listObj = JSONObject(listRaw)
        val msgs = listObj.optJSONArray("messages") ?: return "Nem található levél a(z) '$query' keresésre."
        val out = JSONArray()
        for (i in 0 until minOf(msgs.length(), 10)) {
            val id = msgs.getJSONObject(i).getString("id")
            val metaRaw = authorizedRequest(
                "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date"
            )
            val m = JSONObject(metaRaw)
            val headers = m.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            var from = ""
            var subject = ""
            var date = ""
            for (h in 0 until headers.length()) {
                val ho = headers.getJSONObject(h)
                when (ho.optString("name")) {
                    "From" -> from = ho.optString("value")
                    "Subject" -> subject = ho.optString("value")
                    "Date" -> date = ho.optString("value")
                }
            }
            out.put(JSONObject().apply {
                put("id", id)
                put("from", from)
                put("subject", subject)
                put("date", date)
                put("snippet", m.optString("snippet"))
            })
        }
        return out.toString()
    }

    suspend fun gmailReadMessage(messageId: String): String {
        val raw = authorizedRequest(
            "https://gmail.googleapis.com/gmail/v1/users/me/messages/${messageId.trim()}?format=full"
        )
        val obj = JSONObject(raw)
        val payload = obj.optJSONObject("payload") ?: return obj.optString("snippet")
        val text = extractPlainTextFromGmailPayload(payload)
            .ifBlank { obj.optString("snippet") }
        return text.take(4000)
    }

    suspend fun gmailSendEmail(to: String, subject: String, body: String): String {
        val mime = buildString {
            append("To: ").append(to.trim()).append("\r\n")
            append("Subject: =?UTF-8?B?")
            append(Base64.encodeToString(subject.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            append("?=\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("\r\n")
            append(body)
        }
        val encoded = Base64.encodeToString(
            mime.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payload = JSONObject().put("raw", encoded).toString()
        authorizedRequest("https://gmail.googleapis.com/gmail/v1/users/me/messages/send", "POST", payload)
        return "Gmail üzenet elküldve ($to): $subject"
    }

    private fun extractPlainTextFromGmailPayload(payload: JSONObject): String {
        val bodyData = payload.optJSONObject("body")?.optString("data") ?: ""
        if (bodyData.isNotBlank() && payload.optString("mimeType").startsWith("text/plain")) {
            return decodeBase64Url(bodyData)
        }
        val parts = payload.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                val found = extractPlainTextFromGmailPayload(p)
                if (found.isNotBlank()) return found
            }
        }
        return if (bodyData.isNotBlank()) decodeBase64Url(bodyData) else ""
    }

    private fun decodeBase64Url(data: String): String {
        return try {
            String(Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    // ---- GOOGLE CALENDAR ----

    suspend fun calendarListEvents(daysAhead: Int = 7): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val now = System.currentTimeMillis()
        val end = now + daysAhead.coerceIn(1, 60) * 86_400_000L
        val timeMin = URLEncoder.encode(isoFmt.format(Date(now)), "UTF-8")
        val timeMax = URLEncoder.encode(isoFmt.format(Date(end)), "UTF-8")

        val raw = authorizedRequest(
            "https://www.googleapis.com/calendar/v3/calendars/primary/events?singleEvents=true&orderBy=startTime&timeMin=$timeMin&timeMax=$timeMax&maxResults=25"
        )
        val items = JSONObject(raw).optJSONArray("items") ?: return "Nincs közelgő Google Naptár esemény."
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val ev = items.getJSONObject(i)
            val start = ev.optJSONObject("start")?.let { it.optString("dateTime").ifBlank { it.optString("date") } } ?: ""
            val endStr = ev.optJSONObject("end")?.let { it.optString("dateTime").ifBlank { it.optString("date") } } ?: ""
            out.put(JSONObject().apply {
                put("title", ev.optString("summary", "(Cím nélkül)"))
                put("start", start)
                put("end", endStr)
                put("location", ev.optString("location"))
                put("description", ev.optString("description").take(200))
            })
        }
        return if (out.length() == 0) "Nincs közelgő Google Naptár esemény." else out.toString()
    }

    suspend fun calendarCreateEvent(
        title: String,
        startEpochMs: Long,
        durationMinutes: Int = 60,
        location: String = "",
        description: String = ""
    ): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val endMs = startEpochMs + durationMinutes.coerceAtLeast(5) * 60_000L
        val body = JSONObject().apply {
            put("summary", title)
            if (location.isNotBlank()) put("location", location)
            if (description.isNotBlank()) put("description", description)
            put("start", JSONObject().put("dateTime", isoFmt.format(Date(startEpochMs))))
            put("end", JSONObject().put("dateTime", isoFmt.format(Date(endMs))))
        }.toString()
        authorizedRequest(
            "https://www.googleapis.com/calendar/v3/calendars/primary/events",
            "POST",
            body
        )
        return "Google Naptár esemény létrehozva: $title"
    }

    // ---- GOOGLE SHEETS ----

    suspend fun sheetsReadRange(spreadsheetId: String, range: String): String {
        val encRange = URLEncoder.encode(range.ifBlank { "A1:Z50" }, "UTF-8")
        val raw = authorizedRequest(
            "https://sheets.googleapis.com/v4/spreadsheets/${spreadsheetId.trim()}/values/$encRange"
        )
        val values = JSONObject(raw).optJSONArray("values")
        return values?.toString() ?: "A megadott tartomány üres."
    }

    suspend fun sheetsAppendRow(spreadsheetId: String, range: String, values: List<String>): String {
        val encRange = URLEncoder.encode(range.ifBlank { "A1" }, "UTF-8")
        val payload = JSONObject().apply {
            put("values", JSONArray().put(JSONArray(values)))
        }.toString()
        authorizedRequest(
            "https://sheets.googleapis.com/v4/spreadsheets/${spreadsheetId.trim()}/values/$encRange:append?valueInputOption=USER_ENTERED",
            "POST",
            payload
        )
        return "Sor hozzáfűzve a Google Sheet-hez: ${values.joinToString(", ")}"
    }

    // ---- GOOGLE DRIVE ----

    suspend fun driveSearchFiles(query: String): String {
        val safe = query.replace("'", "\\'")
        val q = if (safe.isBlank()) "trashed = false" else "name contains '$safe' and trashed = false"
        val enc = URLEncoder.encode(q, "UTF-8")
        val raw = authorizedRequest(
            "https://www.googleapis.com/drive/v3/files?q=$enc&pageSize=15&fields=files(id,name,mimeType,modifiedTime,webViewLink)"
        )
        val files = JSONObject(raw).optJSONArray("files") ?: return "Nem található fájl a Google Drive-on."
        return files.toString()
    }

    // ---- GOOGLE TASKS ----

    suspend fun tasksList(): String {
        val raw = authorizedRequest("https://tasks.googleapis.com/tasks/v1/lists/@default/tasks?showCompleted=false&maxResults=25")
        val items = JSONObject(raw).optJSONArray("items") ?: return "Nincs aktív Google Tasks teendő."
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val t = items.getJSONObject(i)
            out.put(JSONObject().apply {
                put("title", t.optString("title"))
                put("notes", t.optString("notes"))
                put("due", t.optString("due"))
            })
        }
        return out.toString()
    }

    suspend fun tasksCreate(title: String, notes: String = ""): String {
        val body = JSONObject().apply {
            put("title", title)
            if (notes.isNotBlank()) put("notes", notes)
        }.toString()
        authorizedRequest("https://tasks.googleapis.com/tasks/v1/lists/@default/tasks", "POST", body)
        return "Google Tasks teendő létrehozva: $title"
    }
}
