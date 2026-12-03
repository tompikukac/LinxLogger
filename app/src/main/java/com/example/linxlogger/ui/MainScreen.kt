package com.example.linxlogger.ui

import android.util.EventLog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.MainViewModel
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.RawReading
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val readings by viewModel.readings.collectAsState()
    val log by viewModel.log.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Linx Logger") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatusCard(state = state, mac = BuildConfig.LINX_DEVICE_MAC)

            Button(
                onClick = if (state is BleState.Disconnected || state is BleState.Error)
                    onConnectClick else onDisconnectClick,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state is BleState.Ready || state is BleState.Connected)
                        MaterialTheme.colorScheme.error
                    else
                        MaterialTheme.colorScheme.primary
                )
            ) {
                Text(
                    when (state) {
                        is BleState.Disconnected, is BleState.Error -> "Connect"
                        is BleState.Connecting -> "Connecting…"
                        is BleState.DiscoveringServices -> "Discovering services…"
                        is BleState.Connected -> "Enabling notifications…"
                        is BleState.Ready -> "Disconnect"
                    }
                )
            }

            if (readings.isNotEmpty()) {
                Text("Raw Notifications (${readings.size})", style = MaterialTheme.typography.titleSmall)
                ReadingsList(readings = readings)
            }

            Text("Event Log", style = MaterialTheme.typography.titleSmall)
            EventLog(log = log)
        }
    }
}

@Composable
fun StatusCard(state: BleState, mac: String) {
    val label = when (state) {
        is BleState.Disconnected -> "Disconnected"
        is BleState.Connecting -> "Connecting…"
        is BleState.Connected -> "Connected"
        is BleState.DiscoveringServices -> "Discovering…"
        is BleState.Ready -> "Ready — receiving data"
        is BleState.Error -> "Error: ${state.message}"
    }
    val color = when (state) {
        is BleState.Disconnected, is BleState.Error -> MaterialTheme.colorScheme.error
        is BleState.Connecting, is BleState.DiscoveringServices -> MaterialTheme.colorScheme.tertiary
        is BleState.Connected, is BleState.Ready -> MaterialTheme.colorScheme.primary
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(color, shape = MaterialTheme.shapes.small)
                )
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                "Device: $mac",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ReadingsList(readings: List<RawReading>) {
    val listState = rememberLazyListState()
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(readings.size) {
        if (readings.isNotEmpty()) listState.animateScrollToItem(readings.size - 1)
    }

    Card(modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 180.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(readings) { reading ->
                Text(
                    "${fmt.format(Date(reading.timestamp))}  ${reading.hex}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun EventLog(log: List<String>) {
    val listState = rememberLazyListState()

    LaunchedEffect(log.size) {
        if (log.isNotEmpty()) listState.animateScrollToItem(log.size - 1)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(log) { entry ->
                Text(
                    entry,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}