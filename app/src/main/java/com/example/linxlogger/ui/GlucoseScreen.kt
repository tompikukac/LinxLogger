package com.example.linxlogger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import com.example.linxlogger.R
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import java.text.SimpleDateFormat
import java.util.*

internal fun Double.mmolText() = String.format(Locale.US, "%.1f", this)

/** Tab 1 (default): current value + readings as a chart or a list (toggle). No connection controls here. */
@Composable
fun GlucoseScreen(
    state: BleState,
    readings: List<GlucoseReading>,
    session: SessionInfo?,
    storedCount: Int,
    style: MeasurementStyle,
    sync: SyncStatus,
    averages: com.example.linxlogger.stats.GlucoseAverages,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlucoseCard(readings = readings, session = session, style = style)
        AveragesCard(averages)
        TimeInRangeCard(averages)
        ConnectionHint(state)
        // Chart by default; the top-right button switches to the list and back.
        var showList by rememberSaveable { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Readings — last 24 h (${readings.size}) · $storedCount stored",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { showList = !showList }) {
                if (showList) Icon(painterResource(R.drawable.ic_show_chart), contentDescription = "Show chart")
                else Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Show list")
            }
        }
        if (readings.isEmpty()) {
            Text(
                "No readings yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
        } else if (showList) {
            HistoryList(readings = readings, modifier = Modifier.weight(1f))
        } else {
            GlucoseChart(readings = readings, modifier = Modifier.weight(1f))
        }
        // Server status at the bottom of the screen, under the chart / list.
        SyncLine(sync)
    }
}

/** "Alice · Server: synced 23:42 · 0 waiting" — only when upload is set up. */
@Composable
private fun SyncLine(sync: SyncStatus) {
    val config = sync.config ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    Text(
        "${config.userName} · ${SyncStatusText.line(sync, now)}",
        style = MaterialTheme.typography.bodySmall,
        color = if (SyncStatusText.isProblem(sync)) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** One line under the value when readings aren't flowing — details live on the Sensor tab. */
@Composable
private fun ConnectionHint(state: BleState) {
    val text = when (state) {
        is BleState.Ready -> return
        is BleState.Connecting, is BleState.DiscoveringServices, is BleState.Connected -> "Connecting to the sensor…"
        is BleState.WaitingForSensor -> "Waiting for the Linx app to reconnect to the sensor"
        is BleState.BluetoothOff -> "Bluetooth is off"
        is BleState.SessionEnded -> "Sensor session ended — see the Sensor tab"
        is BleState.Disconnected -> "Not connected — connect on the Sensor tab"
        is BleState.Error -> "Error: ${state.message}"
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
fun GlucoseCard(readings: List<GlucoseReading>, session: SessionInfo?, style: MeasurementStyle) {
    val latest = readings.lastOrNull()
    // Conditions from the latest record and from the live CGM Status, deduplicated
    val warnings = remember(latest, session) {
        ((latest?.record?.annunciation?.messages ?: emptyList()) +
            (session?.status?.messages ?: emptyList())).distinct()
    }
    val trend = remember(readings) {
        Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
    }
    // Card colour by glucose range; grey when the value is old or the sensor reports a fault.
    val cardColor = style.container ?: MaterialTheme.colorScheme.surfaceContainerHighest
    val textColor = style.content ?: MaterialTheme.colorScheme.onSurface
    val secondaryText = lerp(cardColor, textColor, 0.72f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = cardColor, contentColor = textColor)
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (latest == null) {
                Text("— mmol/L", style = MaterialTheme.typography.headlineMedium)
            } else {
                Text(latest.mmol.mmolText(), fontSize = 48.sp, fontWeight = FontWeight.Bold, color = textColor)
                // Next to the value, centred on it. No arrow on old data: the trend would be stale too.
                if (!style.stale) TrendArrow(trend, textColor, size = 44.dp)
                Column {
                    Text("mmol/L", style = MaterialTheme.typography.titleMedium, color = textColor)
                    Text(
                        if (style.ageMin == 0L) "just now" else "${style.ageMin} min ago",
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText
                    )
                }
            }
        }
        for (w in warnings) {
            Text("⚠ $w", style = MaterialTheme.typography.bodyMedium, color = textColor)
        }
      }
    }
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
fun HistoryList(readings: List<GlucoseReading>, modifier: Modifier = Modifier) {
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

    Card(modifier = modifier.fillMaxWidth()) {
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
