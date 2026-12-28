package hu.zseton.assistant.service

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.data.NoteEntity
import hu.zseton.assistant.tools.PhoneNotesHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AssistantAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastIndexedHash: Int = 0
    private var lastIndexedTime: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg !in PhoneNotesHelper.NOTES_PACKAGES) return
        val now = System.currentTimeMillis()
        if (now - lastIndexedTime < 1500L) return

        val captured = captureNotesAppScreenIfActive() ?: return
        val (_, title, body) = captured
        if (body.length < 8) return
        val hash = (title + body).hashCode()
        if (hash == lastIndexedHash) return
        lastIndexedHash = hash
        lastIndexedTime = now

        scope.launch {
            try {
                val app = application as? AssistantApplication ?: return@launch
                val dao = app.container.db.noteDao()
                val existing = dao.getAll().firstOrNull {
                    it.title.equals(title, ignoreCase = true)
                }
                if (existing != null) {
                    if (body.length >= existing.content.length / 2) {
                        dao.update(existing.copy(content = body, tags = pkg, updatedAt = now))
                    }
                } else {
                    dao.insert(
                        NoteEntity(
                            title = title,
                            content = body,
                            tags = pkg,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun captureNotesAppScreenIfActive(): Triple<String, String, String>? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (pkg !in PhoneNotesHelper.NOTES_PACKAGES) return null

        val lines = mutableListOf<String>()
        collectText(root, lines, depth = 0)
        val filtered = lines
            .map { it.trim() }
            .filter { it.length >= 2 && it !in UI_NOISE }
            .distinct()
        if (filtered.size < 2) return null

        val title = filtered.first().take(60)
        val body = filtered.drop(1).joinToString("\n").take(4000)
        return Triple(pkg, title, body)
    }

    fun readScreenText(): String {
        val root = rootInActiveWindow ?: return "Nem érhető el az aktív ablak tartalma."
        val lines = mutableListOf<String>()
        val pkg = root.packageName?.toString() ?: ""
        collectText(root, lines, depth = 0)
        val header = if (pkg.isNotBlank()) "Aktív alkalmazás: $pkg\n" else ""
        return header + lines.distinct().take(120).joinToString("\n")
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 18 || out.size > 200) return
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrBlank()) out.add(text)
        else if (!desc.isNullOrBlank()) out.add(desc)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            collectText(child, out, depth + 1)
        }
    }

    fun clickNodeWithText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(targetText)
        for (node in matches) {
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.isClickable) {
                    return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                current = current.parent
            }
        }
        return false
    }

    fun runGlobalAction(actionName: String): Boolean {
        val action = when (actionName.lowercase()) {
            "back", "vissza" -> GLOBAL_ACTION_BACK
            "home", "kezdőlap", "kezdolap" -> GLOBAL_ACTION_HOME
            "recents", "előzmények" -> GLOBAL_ACTION_RECENTS
            "notifications", "értesítések" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "gyorsbeállítások" -> GLOBAL_ACTION_QUICK_SETTINGS
            "lock", "zárolás" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
            "screenshot", "képernyőkép" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(action)
    }

    companion object {
        @Volatile
        var instance: AssistantAccessibilityService? = null
            private set

        val isConnected: Boolean
            get() = instance != null

        private val UI_NOISE = setOf(
            "Vissza", "Keresés", "Továbbiak", "Megosztás", "Beállítások", "Jegyzetek", "Feladatok",
            "Back", "Search", "More options", "Share", "Settings", "Notes", "Tasks", "Minden jegyzet"
        )
    }
}
