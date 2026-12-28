package hu.zseton.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.zseton.assistant.data.InventoryItemEntity
import hu.zseton.assistant.data.InventoryStatus
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.theme.AccentCoral
import hu.zseton.assistant.ui.theme.AccentCoralSoft
import hu.zseton.assistant.ui.theme.BgDark
import hu.zseton.assistant.ui.theme.BorderSubtle
import hu.zseton.assistant.ui.theme.StatusAmber
import hu.zseton.assistant.ui.theme.StatusGreen
import hu.zseton.assistant.ui.theme.StatusRose
import hu.zseton.assistant.ui.theme.SurfaceDark
import hu.zseton.assistant.ui.theme.SurfaceElevated
import hu.zseton.assistant.ui.theme.TextPrimary
import hu.zseton.assistant.ui.theme.TextSecondary

private val INVENTORY_LOCATIONS = listOf("Spájz", "Hűtő", "Tisztálkodás", "Tisztítószerek", "Egyéb")

@Composable
fun InventoryScreen(
    viewModel: MainViewModel,
    onTakeInventoryPhoto: (location: String) -> Unit,
    onPickInventoryGallery: (location: String) -> Unit
) {
    val items by viewModel.inventoryItems.collectAsState()
    val isAnalyzing by viewModel.isAnalyzingPhoto.collectAsState()

    var selectedLocation by remember { mutableStateOf("Spájz") }
    var showAddDialog by remember { mutableStateOf(false) }

    val lowCount = items.count { it.status != InventoryStatus.ENOUGH }
    val grouped = remember(items) { items.groupBy { it.location } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Készlet",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (items.isEmpty()) {
                        "Fotózd le, mid van itthon"
                    } else {
                        "${items.size} termék · $lowCount fogytán"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Surface(
                shape = CircleShape,
                color = SurfaceDark,
                modifier = Modifier.size(40.dp)
            ) {
                IconButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Hozzáadás", tint = TextPrimary, modifier = Modifier.size(22.dp))
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Photo Capture Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = SurfaceDark,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Helyszín kiválasztása",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            INVENTORY_LOCATIONS.forEach { loc ->
                                val active = loc == selectedLocation
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (active) AccentCoral else SurfaceElevated,
                                    modifier = Modifier.clickable { selectedLocation = loc }
                                ) {
                                    Text(
                                        text = loc,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        color = if (active) Color(0xFF140A05) else TextPrimary,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }

                        if (isAnalyzing) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = AccentCoral
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Fotó elemzése ($selectedLocation)...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AccentCoral,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { onTakeInventoryPhoto(selectedLocation) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AccentCoral,
                                        contentColor = Color(0xFF140A05)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(19.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Fotózás", fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { onPickInventoryGallery(selectedLocation) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SurfaceElevated,
                                        contentColor = TextPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(19.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Galéria", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        Text(
                            text = "Amit itt lefotózol, azzal az Asszisztens automatikusan számol a bevásárlólistáknál — amiből van elég itthon, azt kihagyja, ami fogytán van, azt jelzi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            if (items.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp, horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Még nincs felvett készlet. Válassz egy helyszínt fent és fotózd le a polcot vagy a csomagodat.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                grouped.forEach { (location, list) ->
                    item(key = "group_$location") {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = SurfaceDark,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = location,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${list.size} tétel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                list.forEachIndexed { idx, item ->
                                    InventoryItemRow(
                                        item = item,
                                        onCycleStatus = { viewModel.cycleInventoryStatus(item) },
                                        onDelete = { viewModel.deleteInventoryItem(item) }
                                    )
                                    if (idx < list.lastIndex) {
                                        HorizontalDivider(color = BorderSubtle.copy(alpha = 0.5f), thickness = 0.5.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var qty by remember { mutableStateOf("") }
        var status by remember { mutableStateOf(InventoryStatus.ENOUGH) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = SurfaceDark,
            title = { Text("Tétel hozzáadása ($selectedLocation)", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Termék neve") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = qty,
                        onValueChange = { qty = it },
                        label = { Text("Mennyiség (opcionális)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            InventoryStatus.ENOUGH to "Van elég",
                            InventoryStatus.LOW to "Fogytán",
                            InventoryStatus.OUT to "Elfogyott"
                        ).forEach { (code, label) ->
                            val active = status == code
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) AccentCoral else SurfaceElevated,
                                modifier = Modifier.clickable { status = code }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color(0xFF140A05) else TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            viewModel.addManualInventoryItem(selectedLocation, name, qty, status)
                            showAddDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCoral, contentColor = Color(0xFF140A05))
                ) { Text("Mentés", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Mégse", color = TextSecondary) }
            }
        )
    }
}

@Composable
private fun InventoryItemRow(
    item: InventoryItemEntity,
    onCycleStatus: () -> Unit,
    onDelete: () -> Unit
) {
    val (label, fg, bg) = when (item.status) {
        InventoryStatus.OUT -> Triple("Elfogyott", StatusRose, StatusRose.copy(alpha = 0.16f))
        InventoryStatus.LOW -> Triple("Fogytán", StatusAmber, StatusAmber.copy(alpha = 0.16f))
        else -> Triple("Van elég", StatusGreen, StatusGreen.copy(alpha = 0.14f))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = TextPrimary
            )
            if (item.quantity.isNotBlank()) {
                Text(
                    text = item.quantity,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = bg,
            modifier = Modifier.clickable { onCycleStatus() }
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = fg,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
            Icon(
                Icons.Rounded.DeleteOutline,
                contentDescription = "Törlés",
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
