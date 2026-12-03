package com.example.linxlogger.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.BuildConfig
import com.example.linxlogger.MainViewModel
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.Trend
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

private fun Double.mmolText() = String.format(Locale.US, "%.1f", this)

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

            GlucoseCard(readings = readings)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = if (state is BleState.Disconnected || state is BleState.Error)
                        onConnectClick else onDisconnectClick,
                    modifier = Modifier.weight(1f),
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
                            is BleState.DiscoveringServices -> "Discovering…"
                            is BleState.Connected -> "Setting up…"
                            is BleState.Ready -> "Disconnect"
                        }
                    )
                }
                if (state is BleState.Ready) {
                    OutlinedButton(
                        onClick = { viewModel.refreshNow() },
                        modifier = Modifier.weight(1f)
                    ) { Text("Refresh now") }
                }
            }

            if (readings.isNotEmpty()) {
                Text("History (${readings.size})", style = MaterialTheme.typography.titleSmall)
                HistoryList(readings = readings)
            }

            Text("Event Log", style = MaterialTheme.typography.titleSmall)
            EventLog(log = log)
        }
    }
}

@Composable
fun GlucoseCard(readings: List<GlucoseReading>) {
    val latest = readings.lastOrNull()
    val trend = remember(readings) {
        Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
    }
    // Tick every 15 s so "x min ago" stays current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(15_000); now = System.currentTimeMillis() }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (latest == null) {
                Text("— mmol/L", style = MaterialTheme.typography.headlineMedium)
            } else {
                Text(
                    latest.mmol.mmolText(),
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold
                )
                Column {
                    Text("mmol/L  ${trend.arrow}", style = MaterialTheme.typography.titleMedium)
                    val ageMin = ((now - latest.epochMillis) / 60_000).coerceAtLeast(0)
                    Text(
                        if (ageMin == 0L) "just now" else "$ageMin min ago",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ageMin > 5) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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
        is BleState.Ready -> "Ready — polling every minute"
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

/** Newest first. */
@Composable
fun HistoryList(readings: List<GlucoseReading>) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val newestFirst = remember(readings) { readings.asReversed() }
    val listState = rememberLazyListState()

    // Lazy lists keep the first visible item anchored, so items inserted above it
    // (newer readings) would stay off-screen. Jump to the newest when it changes.
    val newestKey = newestFirst.firstOrNull()?.record?.timeOffsetMin
    LaunchedEffect(newestKey) {
        if (newestKey != null) listState.scrollToItem(0)
    }

    Card(modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 200.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(newestFirst, key = { it.record.timeOffsetMin }) { r ->
                Text(
                    "${fmt.format(Date(r.epochMillis))}   ${r.mmol.mmolText().padStart(4)} mmol/L",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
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
