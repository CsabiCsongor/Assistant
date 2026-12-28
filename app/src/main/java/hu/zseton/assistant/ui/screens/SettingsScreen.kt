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
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import hu.zseton.assistant.google.GoogleAuthManager
import hu.zseton.assistant.service.AssistantAccessibilityService
import hu.zseton.assistant.service.AssistantNotificationListener
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.theme.AccentPrimary
import hu.zseton.assistant.ui.theme.BgDark
import hu.zseton.assistant.ui.theme.BorderSubtle
import hu.zseton.assistant.ui.theme.StatusGreen
import hu.zseton.assistant.ui.theme.StatusRose
import hu.zseton.assistant.ui.theme.SurfaceDark
import hu.zseton.assistant.ui.theme.SurfaceElevated
import hu.zseton.assistant.ui.theme.TextPrimary
import hu.zseton.assistant.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onRequestStandardPermissions: () -> Unit,
    onRequestBackgroundLocation: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()

    var showGoogleDialog by remember { mutableStateOf(false) }

    val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val hasBgLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    } else hasLocation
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
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Beállítások",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
        }
        HorizontalDivider(color = BorderSubtle, thickness = 0.5.dp)

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. GOOGLE ACCOUNT (Gmail, Calendar, Sheets, Drive, Tasks)
            item {
                SettingsCard(title = "Google fiók") {
                    Text(
                        text = if (settings.isGoogleConnected) {
                            "Csatlakoztatva: ${settings.googleEmail.ifBlank { "Aktív fiók" }}"
                        } else {
                            "Csatlakoztasd a Google fiókodat Gmail, Google Naptár, Google Sheets, Drive és Tasks eléréshez."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.isGoogleConnected) StatusGreen else TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    if (settings.isGoogleConnected) {
                        OutlinedButton(
                            onClick = { viewModel.disconnectGoogle() },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Google fiók leválasztása", color = StatusRose)
                        }
                    } else {
                        Button(
                            onClick = { showGoogleDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = BgDark),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Google fiók csatlakoztatása", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 2. DYNAMIC ISLAND & INTERACTIVE NOTIFICATIONS
            item {
                SettingsCard(title = "Dynamic Island és értesítések") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Xiaomi Dynamic Island", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text(
                                "Felső interaktív buborék és HyperOS fókusz értesítés",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = settings.dynamicIslandEnabled,
                            onCheckedChange = { v -> viewModel.updateSettings { it.copy(dynamicIslandEnabled = v) } },
                            colors = SwitchDefaults.colors(checkedTrackColor = StatusGreen, checkedThumbColor = BgDark)
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hangos válasz (TTS)", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text("Válaszok automatikus felolvasása", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = settings.ttsEnabled,
                            onCheckedChange = { v -> viewModel.updateSettings { it.copy(ttsEnabled = v) } },
                            colors = SwitchDefaults.colors(checkedTrackColor = StatusGreen, checkedThumbColor = BgDark)
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Háttérfigyelés gyakorisága: ${settings.locationPollIntervalSec} mp",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Slider(
                        value = settings.locationPollIntervalSec.toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(locationPollIntervalSec = v.roundToInt()) } },
                        valueRange = 20f..300f
                    )

                    OutlinedButton(
                        onClick = {
                            if (!viewModel.testInteractiveNotificationAndIsland()) {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                )
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, BorderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Értesítés és Dynamic Island tesztelése", color = TextPrimary)
                    }
                }
            }

            // 3. DEVICE PERMISSIONS
            item {
                SettingsCard(title = "Eszköz engedélyek") {
                    Button(
                        onClick = onRequestStandardPermissions,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = BgDark),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Alap engedélyek megadása", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))

                    PermissionItem(
                        title = "GPS helymeghatározás",
                        subtitle = "Helyalapú feladatokhoz",
                        granted = hasLocation,
                        onOpen = onRequestStandardPermissions
                    )
                    PermissionItem(
                        title = "Háttér GPS (Mindig engedélyezve)",
                        subtitle = "Kikapcsolt képernyőnél is figyel",
                        granted = hasBgLocation,
                        onOpen = onRequestBackgroundLocation
                    )
                    PermissionItem(
                        title = "Dynamic Island megjelenítés",
                        subtitle = "Más alkalmazások feletti buborék",
                        granted = hasOverlay,
                        onOpen = {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    )
                    PermissionItem(
                        title = "Telefon Jegyzetek olvasása",
                        subtitle = "Kisegítő szolgáltatás (Xiaomi Jegyzetek / Keep)",
                        granted = hasAccessibility,
                        onOpen = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    )
                    PermissionItem(
                        title = "Értesítésfigyelő",
                        subtitle = "Más appok értesítéseinek olvasása",
                        granted = hasNotifListener,
                        onOpen = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    )
                    PermissionItem(
                        title = "Tárhely hozzáférés",
                        subtitle = "Helyi fájlok olvasása",
                        granted = hasAllFiles,
                        onOpen = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                try {
                                    context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                                    )
                                } catch (_: Exception) {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                }
                            }
                        }
                    )
                    PermissionItem(
                        title = "Akkumulátor-optimalizálás ki",
                        subtitle = "Ne állítsa le a háttérfigyelőt",
                        granted = ignoringBatteryOpt,
                        onOpen = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                                )
                            } catch (_: Exception) {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }
                        }
                    )
                    PermissionItem(
                        title = "Fényerő és rendszerbeállítások",
                        subtitle = "Képernyő fényerejének állítása",
                        granted = hasWriteSettings,
                        onOpen = {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    )
                    PermissionItem(
                        title = "Ne zavarjanak hozzáférés",
                        subtitle = "Telefon némításához",
                        granted = hasDndAccess,
                        onOpen = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showGoogleDialog) {
        var clientId by remember { mutableStateOf(settings.googleClientId) }
        AlertDialog(
            onDismissRequest = { showGoogleDialog = false },
            containerColor = SurfaceDark,
            title = { Text("Google fiók csatlakoztatása", color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Add meg a Google Cloud OAuth 2.0 Client ID-dat (Android / Desktop típus, engedélyezett Redirect URI: ${GoogleAuthManager.REDIRECT_URI}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("Google OAuth Client ID") },
                        placeholder = { Text("xxxx.apps.googleusercontent.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (clientId.isNotBlank()) {
                            val intent = viewModel.buildGoogleSignInIntent(clientId)
                            context.startActivity(intent)
                            showGoogleDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = BgDark)
                ) {
                    Text("Bejelentkezés")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGoogleDialog = false }) { Text("Mégse", color = TextSecondary) }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceDark,
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun PermissionItem(
    title: String,
    subtitle: String,
    granted: Boolean,
    onOpen: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        if (granted) {
            Text(
                text = "Aktív",
                style = MaterialTheme.typography.labelMedium,
                color = StatusGreen,
                fontWeight = FontWeight.SemiBold
            )
        } else {
            OutlinedButton(
                onClick = onOpen,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, BorderSubtle),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text("Beállítás", color = TextPrimary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
