package hu.zseton.assistant.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import hu.zseton.assistant.service.AssistantAccessibilityService
import hu.zseton.assistant.service.AssistantNotificationListener
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.theme.AccentCoral
import hu.zseton.assistant.ui.theme.AccentCoralSoft
import hu.zseton.assistant.ui.theme.BgDark
import hu.zseton.assistant.ui.theme.StatusGreen
import hu.zseton.assistant.ui.theme.SurfaceDark
import hu.zseton.assistant.ui.theme.SurfaceElevated
import hu.zseton.assistant.ui.theme.TextPrimary
import hu.zseton.assistant.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onPickGoogleAccount: () -> Unit,
    onRequestStandardPermissions: () -> Unit,
    onRequestBackgroundLocation: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()

    val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val hasBgLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    } else hasLocation
    val hasCalendar = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true
    val hasNotifListener = AssistantNotificationListener.isConnected
    val hasAccessibility = AssistantAccessibilityService.isConnected
    val hasWriteSettings = Settings.System.canWrite(context)
    val hasDndAccess = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted
    val ignoringBatteryOpt = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Beállítások",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                color = TextPrimary
            )
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. GOOGLE ACCOUNT (Simple 1-tap Android Account Picker — no developer IDs!)
            item {
                SettingsSectionCard(title = "Google fiók és Naptár") {
                    Text(
                        text = if (settings.googleEmail.isNotBlank()) {
                            "Kiválasztott fiók: ${settings.googleEmail}"
                        } else {
                            "Válaszd ki a telefonodon lévő Google fiókodat egy érintéssel."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.googleEmail.isNotBlank()) StatusGreen else TextSecondary
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onPickGoogleAccount,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCoral, contentColor = Color(0xFF140A05)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = if (settings.googleEmail.isNotBlank()) "Fiók módosítása" else "Google fiók kiválasztása",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    PermissionRow(
                        title = "Google Naptár",
                        subtitle = "Automatikusan szinkronizál a telefon naptárával",
                        granted = hasCalendar,
                        onOpen = onRequestStandardPermissions
                    )
                    PermissionRow(
                        title = "Google Keep és Jegyzetek",
                        subtitle = "Jegyzetek olvasása a telefon alkalmazásaiból",
                        granted = hasAccessibility,
                        onOpen = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    )
                }
            }

            // 2. DYNAMIC ISLAND & INTERACTIVE NOTIFICATIONS
            item {
                SettingsSectionCard(title = "Értesítések és Dynamic Island") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Dynamic Island", style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
                            Text("Felső lebegő interaktív értesítés", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = settings.dynamicIslandEnabled,
                            onCheckedChange = { v -> viewModel.updateSettings { it.copy(dynamicIslandEnabled = v) } },
                            colors = SwitchDefaults.colors(checkedTrackColor = AccentCoral, checkedThumbColor = Color(0xFF140A05))
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hangos válasz", style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
                            Text("Válaszok felolvasása", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = settings.ttsEnabled,
                            onCheckedChange = { v -> viewModel.updateSettings { it.copy(ttsEnabled = v) } },
                            colors = SwitchDefaults.colors(checkedTrackColor = AccentCoral, checkedThumbColor = Color(0xFF140A05))
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Helyfigyelés gyakorisága: ${settings.locationPollIntervalSec} mp",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Slider(
                        value = settings.locationPollIntervalSec.coerceIn(5, 120).toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(locationPollIntervalSec = v.roundToInt()) } },
                        valueRange = 5f..120f,
                        colors = SliderDefaults.colors(thumbColor = AccentCoral, activeTrackColor = AccentCoral)
                    )

                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            if (!viewModel.testInteractiveNotificationAndIsland()) {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated, contentColor = TextPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text("Dynamic Island tesztelése", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // 3. DEVICE PERMISSIONS (Plain Hungarian)
            item {
                SettingsSectionCard(title = "Telefon hozzáférések") {
                    Button(
                        onClick = onRequestStandardPermissions,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCoral, contentColor = Color(0xFF140A05)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text("Alap engedélyek megadása", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(12.dp))

                    PermissionRow("Helymeghatározás", "Helyhez kötött feladatokhoz", hasLocation, onRequestStandardPermissions)
                    PermissionRow("Háttér helymeghatározás", "Kikapcsolt kijelzőnél is figyel", hasBgLocation, onRequestBackgroundLocation)
                    PermissionRow("Dynamic Island megjelenítés", "Lebegő ablak más appok felett", hasOverlay) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }
                    PermissionRow("Értesítések olvasása", "Bejövő üzenetek figyeléséhez", hasNotifListener) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                    PermissionRow("Fájlok elérése", "Helyi dokumentumok olvasása", hasAllFiles) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                            } catch (_: Exception) {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        }
                    }
                    PermissionRow("Ne állítsa le a háttérben", "Akkumulátor-korlátozás kikapcsolása", ignoringBatteryOpt) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                        } catch (_: Exception) {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                    PermissionRow("Fényerő állítása", "Kijelző fényerejének vezérlése", hasWriteSettings) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
                    }
                    PermissionRow("Némítás kezelése", "Ne zavarjanak mód vezérlése", hasDndAccess) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = SurfaceDark,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onOpen: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        if (granted) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = StatusGreen.copy(alpha = 0.14f)
            ) {
                Text(
                    text = "Aktív",
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusGreen,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = AccentCoralSoft
            ) {
                Button(
                    onClick = onOpen,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoralSoft, contentColor = AccentCoral),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Engedélyez", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
