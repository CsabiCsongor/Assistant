package hu.zseton.assistant.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Interactive Xiaomi-style Dynamic Island pill floating cleanly around the top camera cutout.
 * Tapping toggles between compact capsule and expanded interactive card (Megnyitás / Szünet / Kész).
 */
object DynamicIslandOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null
    private var windowManager: WindowManager? = null
    private var autoHideRunnable: Runnable? = null

    fun canShow(context: Context): Boolean {
        val app = context.applicationContext as? AssistantApplication ?: return false
        return app.container.settingsStore.current().dynamicIslandEnabled &&
            Settings.canDrawOverlays(context)
    }

    fun show(
        context: Context,
        title: String,
        message: String,
        taskId: Long? = null,
        notificationId: Int? = null,
        expandedInitially: Boolean = true,
        autoHideMs: Long = 14_000L
    ) {
        if (!canShow(context)) return
        val appCtx = context.applicationContext
        mainHandler.post {
            try {
                dismissInternal()
                val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
                windowManager = wm

                val dm = appCtx.resources.displayMetrics
                fun dp(v: Int): Int = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), dm
                ).toInt()

                var isExpanded = expandedInitially

                val root = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(12))
                    elevation = dp(12).toFloat()
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#FF090A0D"))
                        cornerRadius = dp(26).toFloat()
                        setStroke(dp(1), Color.parseColor("#FF2A2E39"))
                    }
                }

                // Header row (always visible in both compact pill & expanded card)
                val headerRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val statusDot = View(appCtx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                        marginEnd = dp(10)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#FF34D399"))
                    }
                }

                val titleTv = TextView(appCtx).apply {
                    text = title
                    setTextColor(Color.parseColor("#FFF5F6F8"))
                    textSize = 14f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val toggleHint = TextView(appCtx).apply {
                    text = if (isExpanded) "▴" else "▾"
                    setTextColor(Color.parseColor("#FF8E95A2"))
                    textSize = 13f
                    setPadding(dp(8), 0, 0, 0)
                }

                headerRow.addView(statusDot)
                headerRow.addView(titleTv)
                headerRow.addView(toggleHint)
                root.addView(headerRow)

                // Expandable body + interactive buttons
                val detailsBox = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (isExpanded) View.VISIBLE else View.GONE
                    setPadding(0, dp(8), 0, 0)
                }

                val msgTv = TextView(appCtx).apply {
                    text = message
                    setTextColor(Color.parseColor("#FFD1D5DB"))
                    textSize = 13f
                    maxLines = 5
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dp(2).toFloat(), 1f)
                }
                detailsBox.addView(msgTv)

                val actionsRow = LinearLayout(appCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, dp(10), 0, 0)
                }

                fun pillButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
                    return TextView(appCtx).apply {
                        text = label
                        setTextColor(Color.parseColor(fgHex))
                        textSize = 12f
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor(bgHex))
                            cornerRadius = dp(18).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            marginStart = dp(8)
                        }
                        setOnClickListener { onClick() }
                    }
                }

                if (taskId != null && taskId > 0) {
                    actionsRow.addView(
                        pillButton("Szünet", "#FF1E222B", "#FFE5E7EB") {
                            CoroutineScope(Dispatchers.IO).launch {
                                val app = appCtx as? AssistantApplication ?: return@launch
                                app.container.db.taskDao().setEnabled(taskId, false)
                                AssistantMonitorService.syncWithTasks(appCtx)
                            }
                            if (notificationId != null) {
                                NotificationManagerCompat.from(appCtx).cancel(notificationId)
                            }
                            dismiss()
                        }
                    )
                }

                actionsRow.addView(
                    pillButton("Megnyitás", "#FFF5F6F8", "#FF0B0C0F") {
                        val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        appCtx.startActivity(openIntent)
                        dismiss()
                    }
                )

                actionsRow.addView(
                    pillButton("Kész", "#FF1E222B", "#FF9CA3AF") {
                        if (notificationId != null) {
                            NotificationManagerCompat.from(appCtx).cancel(notificationId)
                        }
                        dismiss()
                    }
                )

                detailsBox.addView(actionsRow)
                root.addView(detailsBox)

                val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }

                val expandedWidth = (dm.widthPixels * 0.92f).toInt().coerceAtMost(dp(380))
                val compactWidth = dp(215)

                val statusBarResId = appCtx.resources.getIdentifier("status_bar_height", "dimen", "android")
                val statusBarHeight = if (statusBarResId > 0) {
                    appCtx.resources.getDimensionPixelSize(statusBarResId)
                } else {
                    dp(36)
                }
                val safeTopOffset = statusBarHeight + dp(12)

                val params = WindowManager.LayoutParams(
                    if (isExpanded) expandedWidth else compactWidth,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = safeTopOffset
                }

                headerRow.setOnClickListener {
                    isExpanded = !isExpanded
                    detailsBox.visibility = if (isExpanded) View.VISIBLE else View.GONE
                    toggleHint.text = if (isExpanded) "▴" else "▾"
                    params.width = if (isExpanded) expandedWidth else compactWidth
                    try {
                        wm.updateViewLayout(root, params)
                    } catch (_: Exception) {
                    }
                    scheduleAutoHide(if (isExpanded) 18_000L else 6_000L)
                }

                root.scaleX = 0.86f
                root.scaleY = 0.86f
                root.alpha = 0f
                wm.addView(root, params)
                currentView = root

                root.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(260)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()

                scheduleAutoHide(autoHideMs)
            } catch (_: Exception) {
            }
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun scheduleAutoHide(delayMs: Long) {
        autoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { dismissInternal() }
        autoHideRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun dismissInternal() {
        autoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        autoHideRunnable = null
        val v = currentView ?: return
        currentView = null
        try {
            windowManager?.removeViewImmediate(v)
        } catch (_: Exception) {
        }
    }
}
