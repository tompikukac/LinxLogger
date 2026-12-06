package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.device.DeviceCandidate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicePickerScreen(
    candidates: List<DeviceCandidate>,
    scanning: Boolean,
    current: CgmDevice?,
    onSelect: (CgmDevice) -> Unit,
    onRescan: () -> Unit,
    onClose: () -> Unit,
) {
    var showAll by remember { mutableStateOf(false) }
    val cgms = candidates.filter { it.looksLikeCgm }
    val others = candidates.filter { !it.looksLikeCgm }

    // System Back closes the picker (it used to leave the app).
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            LinxTopBar(
                title = "Choose sensor",
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Scanning…", style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedButton(onClick = onRescan) { Text("Scan again") }
                }
            }
            Text(
                "Only sensors already paired by the Linx app can be used. " +
                    "After a sensor change, wait until the Linx app shows readings, then pick the new sensor here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cgms.isEmpty()) {
                    item {
                        Text(
                            if (scanning) "Looking for Linx sensors…" else "No Linx sensor found.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(cgms, key = { it.device.mac }) { c ->
                    CandidateRow(c, isCurrent = c.device.mac.equals(current?.mac, true), onSelect)
                }
                if (others.isNotEmpty()) {
                    item {
                        TextButton(onClick = { showAll = !showAll }) {
                            Text(if (showAll) "Hide other paired devices" else "Show other paired devices (${others.size})")
                        }
                    }
                    if (showAll) {
                        items(others, key = { it.device.mac }) { c ->
                            CandidateRow(c, isCurrent = c.device.mac.equals(current?.mac, true), onSelect)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateRow(c: DeviceCandidate, isCurrent: Boolean, onSelect: (CgmDevice) -> Unit) {
    val enabled = c.bonded
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onSelect(c.device) },
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                c.device.label + if (isCurrent) "  ✓" else "",
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
            )
            val details = buildList {
                add(c.device.mac)
                if (c.connectedNow) add("connected (Linx app)")
                if (!c.bonded) add("not paired — pair it in the Linx app first")
                c.rssi?.let { add("$it dBm") }
            }
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
