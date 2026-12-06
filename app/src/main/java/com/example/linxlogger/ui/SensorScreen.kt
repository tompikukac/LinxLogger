package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.example.linxlogger.ui.theme.OnTitleBar
import com.example.linxlogger.ui.theme.TitleBar
import com.example.linxlogger.ui.theme.CvHigh
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
import java.text.SimpleDateFormat
import java.util.*

/**
 * Sensor section at the top of Settings (was its own tab until 2026-12-06): connection state,
 * sensor, Connect / Disconnect, Refresh, and the event log as a row that opens [EventLogScreen].
 */
@Composable
fun SensorSection(
    state: BleState,
    device: CgmDevice?,
    session: SessionInfo?,
    log: List<String>,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onChangeSensor: () -> Unit,
    lastReadingMillis: Long?,
    onOpenLog: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusCard(state = state, device = device, session = session, onChangeSensor = onChangeSensor)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val active = state is BleState.Ready || state is BleState.Connected ||
                state is BleState.WaitingForSensor || state is BleState.BluetoothOff
            Button(
                onClick = when (state) {
                    is BleState.Disconnected, is BleState.Error -> onConnect
                    is BleState.SessionEnded -> onChangeSensor
                    else -> onDisconnect
                },
                modifier = Modifier.weight(1f),
                colors = if (active) ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ) else ButtonDefaults.buttonColors()
            ) {
                Text(
                    when (state) {
                        is BleState.Disconnected, is BleState.Error -> "Connect"
                        is BleState.Connecting -> "Connecting…"
                        is BleState.DiscoveringServices -> "Discovering…"
                        is BleState.Connected -> "Setting up…"
                        is BleState.Ready, is BleState.WaitingForSensor,
                        is BleState.BluetoothOff -> "Disconnect"
                        is BleState.SessionEnded -> "Choose sensor"
                    }
                )
            }
        }

        // Event log: one clickable row; the full log opens on its own screen.
        Card(onClick = onOpenLog, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Event log", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        // Plain words here; the technical lines are in the log itself.
                        lastReadingMillis?.let { "Last reading " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it)) }
                            ?: "No readings yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "${log.size} ›",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

/** Full-screen event log (from Settings → Event log); Back or the arrow returns. */
@Composable
fun EventLogScreen(log: List<String>, onBack: () -> Unit, measurement: MeasurementStyle, onRefresh: (() -> Unit)? = null) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            LinxTopBar(
                title = "Event log",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                // "Refresh now" (poll at once) lives here since 2026-12-06 — only while connected.
                actions = {
                    if (onRefresh != null) TextButton(
                        onClick = onRefresh,
                        colors = ButtonDefaults.textButtonColors(contentColor = measurement.content ?: OnTitleBar)
                    ) { Text("Refresh now") }
                },
                // Same colour as the tabs (burgundy only without a reading).
                containerColor = measurement.container ?: TitleBar,
                contentColor = measurement.content ?: OnTitleBar,
            )
        }
    ) { padding ->
        EventLog(log = log, modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp))
    }
}

@Composable
fun StatusCard(state: BleState, device: CgmDevice?, session: SessionInfo?, onChangeSensor: () -> Unit) {
    val label = when (state) {
        is BleState.Disconnected -> "Disconnected"
        is BleState.Connecting -> "Connecting…"
        is BleState.Connected -> "Connected"
        is BleState.DiscoveringServices -> "Discovering…"
        is BleState.Ready -> "Connected — readings every minute"
        is BleState.WaitingForSensor -> waitingText(state)
        is BleState.BluetoothOff -> "Bluetooth is off — reconnects when it's turned on"
        is BleState.SessionEnded ->
            (if (state.stoppedEarly) "Sensor session stopped" else "Sensor session ended") +
                " — switches automatically once the Linx app connects a new sensor"
        is BleState.Error -> "Error: ${state.message}"
    }
    // Traffic light (2026-12-06): green = readings coming in, amber = on the way, red = stopped.
    val color = when (state) {
        is BleState.Disconnected, is BleState.Error, is BleState.BluetoothOff,
        is BleState.SessionEnded -> CvHigh
        is BleState.Connecting, is BleState.DiscoveringServices, is BleState.Connected,
        is BleState.WaitingForSensor -> CvBorderline
        is BleState.Ready -> CvGood
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(color, shape = androidx.compose.foundation.shape.CircleShape)
                )
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Sensor: ${device?.label ?: "none"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onChangeSensor, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Change", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (session != null) {
                Text(
                    sessionText(session),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** "Waiting for the Linx app to reconnect (next check 00:12:05)" */
private fun waitingText(state: BleState.WaitingForSensor): String {
    val base = "Waiting for the Linx app to reconnect"
    val next = state.nextRetryAtMillis ?: return "$base…"
    val at = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(next))
    return "$base (next check $at)"
}

/** "Sensor day 9 of 15 · ends Thu 10 Dec 18:07" */
private fun sessionText(session: SessionInfo): String {
    val now = System.currentTimeMillis()
    val day = ((now - session.start.epochMillis) / 86_400_000L) + 1
    val end = session.endsAtMillis ?: return "Sensor day $day"
    val totalDays = (session.runTimeHours ?: 0) / 24
    val fmt = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())
    return if (now >= end) "Sensor session ended ${fmt.format(Date(end))}"
    else "Sensor day $day of $totalDays · ends ${fmt.format(Date(end))}"
}

@Composable
fun EventLog(log: List<String>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()

    LaunchedEffect(log.size) {
        if (log.isNotEmpty()) listState.animateScrollToItem(log.size - 1)
    }

    Card(modifier = modifier.fillMaxWidth()) {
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
