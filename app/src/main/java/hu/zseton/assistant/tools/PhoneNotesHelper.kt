package hu.zseton.assistant.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import hu.zseton.assistant.data.AppDatabase
import hu.zseton.assistant.data.NoteEntity
import hu.zseton.assistant.service.AssistantAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * Reads notes from the phone's native Notes app (Xiaomi/HyperOS MIUI Notes, Google Keep, Samsung Notes)
 * via:
 * 1. Native MIUI Notes ContentProvider (if exposed on device)
 * 2. Passive Accessibility index captured whenever the user opens their phone Notes app
 * 3. Live screen reading if a Notes app is currently open
 * 4. External text/markdown files on storage if All Files access is granted
 */
class PhoneNotesHelper(
    private val context: Context,
    private val db: AppDatabase,
    private val deviceHelper: DeviceControlHelper
) {
    private val knownNotesPackages = listOf(
        "com.miui.notes",
        "com.google.android.keep",
        "com.samsung.android.app.notes",
        "com.oneplus.note",
        "com.coloros.note",
        "com.huawei.notepad",
        "md.obsidian",
        "com.microsoft.office.onenote"
    )

    fun findInstalledNotesAppPackage(): String? {
        val pm = context.packageManager
        return knownNotesPackages.firstOrNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) != null
        }
    }

    fun openPhoneNotesApp(): String {
        val pkg = findInstalledNotesAppPackage()
            ?: return "Nem találtam telepített Jegyzetek alkalmazást a telefonon."
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return "Nem indítható a Jegyzetek alkalmazás."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Megnyitottam a telefon Jegyzetek alkalmazását ($pkg)."
    }

    suspend fun searchPhoneNotes(query: String): String {
        val results = JSONArray()
        val seen = HashSet<String>()

        // 1. Try Xiaomi / MIUI Notes ContentProvider directly
        readMiuiNotesProvider(query).forEach { obj ->
            val key = "${obj.optString("title")}_${obj.optString("content").take(60)}"
            if (seen.add(key)) results.put(obj)
        }

        // 2. Check live screen if user currently has a Notes app open
        val acc = AssistantAccessibilityService.instance
        if (acc != null) {
            val live = acc.captureNotesAppScreenIfActive()
            if (live != null) {
                val (pkg, title, body) = live
                if (matchesFuzzy("$title $body", query)) {
                    val key = "${title}_${body.take(60)}"
                    if (seen.add(key)) {
                        results.put(JSONObject().apply {
                            put("source", "aktív_jegyzet_app ($pkg)")
                            put("title", title)
                            put("content", body)
                        })
                    }
                }
            }
        }

        // 3. Cached notes indexed from phone Notes app + shared notes
        val cached = filterNotesFuzzy(db.noteDao().getAll(), query)
        for (n in cached) {
            val key = "${n.title}_${n.content.take(60)}"
            if (seen.add(key)) {
                results.put(JSONObject().apply {
                    put("source", n.tags.ifBlank { "telefon_jegyzetek" })
                    put("title", n.title)
                    put("content", n.content)
                })
            }
        }

        // 4. External storage .txt/.md files if granted
        val ext = deviceHelper.searchExternalTextNotes(query)
        for (e in ext) {
            results.put(e)
        }

        if (results.length() == 0) {
            val hint = if (!AssistantAccessibilityService.isConnected) {
                " Tipp: Kapcsold be a Kisegítő szolgáltatást (Beállítások -> Engedélyek), majd nyisd meg egyszer a telefon Jegyzetek appját, hogy az Asszisztens szinkronizálni tudja!"
            } else {
                " Nyisd meg egyszer a telefonod Jegyzetek alkalmazásában a keresett jegyzetet, hogy az Asszisztens biztosan lássa."
            }
            return "Nem találtam a(z) '$query' keresésnek megfelelő jegyzetet a telefon jegyzetei között.$hint"
        }

        return results.toString()
    }

    private fun readMiuiNotesProvider(query: String): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val uris = listOf(
            Uri.parse("content://notes/note"),
            Uri.parse("content://com.miui.notes.provider/note")
        )
        for (uri in uris) {
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val cols = cursor.columnNames.toList()
                    val snippetIdx = cols.indexOfFirst { it.equals("snippet", true) || it.equals("content", true) }
                    val subjectIdx = cols.indexOfFirst { it.equals("subject", true) || it.equals("title", true) }
                    while (cursor.moveToNext() && list.size < 30) {
                        val title = if (subjectIdx >= 0) cursor.getString(subjectIdx) ?: "" else ""
                        val snippet = if (snippetIdx >= 0) cursor.getString(snippetIdx) ?: "" else ""
                        if (title.isBlank() && snippet.isBlank()) continue
                        if (matchesFuzzy("$title $snippet", query)) {
                            list.add(JSONObject().apply {
                                put("source", "xiaomi_jegyzetek")
                                put("title", title.ifBlank { snippet.lines().firstOrNull()?.take(40) ?: "Jegyzet" })
                                put("content", snippet)
                            })
                        }
                    }
                }
            } catch (_: Exception) {
                // Provider may be restricted on newer HyperOS versions; fallback handles it cleanly
            }
        }
        return list
    }

    companion object {
        val NOTES_PACKAGES = setOf(
            "com.miui.notes",
            "com.google.android.keep",
            "com.samsung.android.app.notes",
            "com.oneplus.note",
            "com.coloros.note",
            "com.huawei.notepad",
            "md.obsidian",
            "com.microsoft.office.onenote"
        )

        fun normalize(input: String): String {
            val nfd = Normalizer.normalize(input.lowercase(Locale.getDefault()), Normalizer.Form.NFD)
            return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        }

        fun matchesFuzzy(haystackRaw: String, queryRaw: String): Boolean {
            val clean = queryRaw.trim()
            if (clean.isEmpty()) return true
            val haystack = normalize(haystackRaw)
            val normQuery = normalize(clean)
            if (haystack.contains(normQuery)) return true
            if (haystack.replace(Regex("\\s+"), "").contains(normQuery.replace(Regex("\\s+"), ""))) return true
            val tokens = normQuery.split(Regex("\\s+")).filter { it.length >= 3 }
            return tokens.isNotEmpty() && tokens.any { haystack.contains(it) }
        }

        fun filterNotesFuzzy(notes: List<NoteEntity>, query: String): List<NoteEntity> {
            val clean = query.trim()
            if (clean.isEmpty()) return notes
            val normQuery = normalize(clean)
            val compactQuery = normQuery.replace(Regex("\\s+"), "")
            val tokens = normQuery.split(Regex("\\s+")).filter { it.length >= 2 }

            val strong = notes.filter { n ->
                val h = normalize("${n.title} ${n.content} ${n.tags}")
                h.contains(normQuery) || h.replace(Regex("\\s+"), "").contains(compactQuery)
            }
            if (strong.isNotEmpty()) return strong

            if (tokens.isNotEmpty()) {
                val allTokens = notes.filter { n ->
                    val h = normalize("${n.title} ${n.content} ${n.tags}")
                    tokens.all { h.contains(it) }
                }
                if (allTokens.isNotEmpty()) return allTokens

                return notes.filter { n ->
                    val h = normalize("${n.title} ${n.content} ${n.tags}")
                    tokens.any { it.length >= 3 && h.contains(it) }
                }
            }
            return emptyList()
        }
    }
}
