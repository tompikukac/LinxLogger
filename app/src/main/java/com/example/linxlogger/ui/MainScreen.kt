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
import com.example.linxlogger.MainViewModel
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.device.CgmDevice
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
    val session by viewModel.session.collectAsState()
    val storedCount by viewModel.storedCount.collectAsState()
    val device by viewModel.device.collectAsState()
    val showPicker by viewModel.showPicker.collectAsState()
    val candidates by viewModel.candidates.collectAsState()
    val scanning by viewModel.scanning.collectAsState()

    if (showPicker) {
        DevicePickerScreen(
            candidates = candidates,
            scanning = scanning,
            current = device,
            onSelect = viewModel::selectDevice,
            onRescan = viewModel::rescan,
            onClose = viewModel::closePicker,
        )
        return
    }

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
            StatusCard(state = state, device = device, session = session, onChangeSensor = viewModel::openPicker)

            PowerCard()

            GlucoseCard(readings = readings, session = session)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = when (state) {
                        is BleState.Disconnected, is BleState.Error -> onConnectClick
                        is BleState.SessionEnded -> viewModel::openPicker
                        else -> onDisconnectClick
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state is BleState.Ready || state is BleState.Connected ||
                            state is BleState.WaitingForSensor || state is BleState.BluetoothOff)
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
                            is BleState.Ready, is BleState.WaitingForSensor,
                            is BleState.BluetoothOff -> "Disconnect"
                            is BleState.SessionEnded -> "Choose sensor"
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
                Text(
                    "History — last 24 h (${readings.size}) · $storedCount stored",
                    style = MaterialTheme.typography.titleSmall
                )
                HistoryList(readings = readings)
            }

            Text("Event Log", style = MaterialTheme.typography.titleSmall)
            EventLog(log = log)
        }
    }
}

@Composable
fun GlucoseCard(readings: List<GlucoseReading>, session: SessionInfo?) {
    val latest = readings.lastOrNull()
    // Conditions from the latest record and from the live CGM Status, deduplicated
    val warnings = remember(latest, session) {
        ((latest?.record?.annunciation?.messages ?: emptyList()) +
            (session?.status?.messages ?: emptyList())).distinct()
    }
    val severe = latest?.record?.annunciation?.isSevere == true || session?.status?.isSevere == true
    val trend = remember(readings) {
        Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
    }
    // Tick every 15 s so "x min ago" stays current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(15_000); now = System.currentTimeMillis() }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (latest == null) {
                Text("— mmol/L", style = MaterialTheme.typography.headlineMedium)
            } else {
                Text(
                    latest.mmol.mmolText(),
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold,
                    // A severe sensor condition makes the value unreliable: grey it out
                    color = if (severe) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.onSurface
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
        for (w in warnings) {
            Text(
                "⚠ $w",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
      }
    }
}

@Composable
fun StatusCard(state: BleState, device: CgmDevice?, session: SessionInfo?, onChangeSensor: () -> Unit) {
    val label = when (state) {
        is BleState.Disconnected -> "Disconnected"
        is BleState.Connecting -> "Connecting…"
        is BleState.Connected -> "Connected"
        is BleState.DiscoveringServices -> "Discovering…"
        is BleState.Ready -> "Ready — polling every minute"
        is BleState.WaitingForSensor -> waitingText(state)
        is BleState.BluetoothOff -> "Bluetooth is off — reconnects when it's turned on"
        is BleState.SessionEnded ->
            (if (state.stoppedEarly) "Sensor session stopped" else "Sensor session ended") +
                " — switches automatically once the Linx app connects a new sensor"
        is BleState.Error -> "Error: ${state.message}"
    }
    val color = when (state) {
        is BleState.Disconnected, is BleState.Error, is BleState.BluetoothOff,
        is BleState.SessionEnded -> MaterialTheme.colorScheme.error
        is BleState.Connecting, is BleState.DiscoveringServices,
        is BleState.WaitingForSensor -> MaterialTheme.colorScheme.tertiary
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

/** "Sensor out of reach — reconnecting (retry #3 at 00:12)" */
private fun waitingText(state: BleState.WaitingForSensor): String {
    val base = "Sensor out of reach — reconnecting"
    val next = state.nextRetryAtMillis ?: return "$base…"
    val at = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(next))
    return "$base (fresh attempt #${state.attempt} at $at)"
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

private sealed interface HistoryRow {
    val key: String
    data class Reading(val r: GlucoseReading) : HistoryRow {
        override val key get() = "r${r.record.timeOffsetMin}"
    }
    data class Gap(val missingMin: Int, val afterOffset: Int) : HistoryRow {
        override val key get() = "g$afterOffset"
    }
}

/** Newest first, with a marker row wherever minutes are missing. */
@Composable
fun HistoryList(readings: List<GlucoseReading>) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val rows = remember(readings) {
        val gaps = CgmParser.findGaps(readings.map { it.record.timeOffsetMin })
            .associateBy { it.afterOffset }
        buildList {
            for (r in readings.asReversed()) {
                // A gap "after" offset X sits just above X in a newest-first list
                gaps[r.record.timeOffsetMin]?.let { add(HistoryRow.Gap(it.missingMin, it.afterOffset)) }
                add(HistoryRow.Reading(r))
            }
        }
    }
    val listState = rememberLazyListState()

    // Lazy lists keep the first visible item anchored, so items inserted above it
    // (newer readings) would stay off-screen. Jump to the newest when it changes.
    val newestKey = readings.lastOrNull()?.record?.timeOffsetMin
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
            items(rows, key = { it.key }) { row ->
                when (row) {
                    is HistoryRow.Reading -> {
                        val r = row.r
                        val flag = if (r.record.annunciation.isEmpty) "" else "  ⚠"
                        Text(
                            "${fmt.format(Date(r.epochMillis))}   ${r.mmol.mmolText().padStart(4)} mmol/L$flag",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }
                    is HistoryRow.Gap -> Text(
                        "   ┄ ${row.missingMin} min missing ┄",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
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
