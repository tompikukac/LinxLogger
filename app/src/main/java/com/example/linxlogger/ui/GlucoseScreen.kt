package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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

/** Readings shown in the list on the Glucose tab; the rest is behind "Show all". */
private const val SHORT_LIST = 60

/** Fixed chart height on the scrolling Glucose tab (plan C, 2026-12-06). */
private val CHART_HEIGHT = 170.dp

/**
 * Tab 1 (default), one scrolling page: current value, then the readings card (range buttons, list
 * toggle, chart with fixed height or a short list with "Show all" → full list screen), averages,
 * time in range, server line.
 * No connection controls here.
 */
@Composable
fun GlucoseScreen(
    state: BleState,
    readings: List<GlucoseReading>,
    session: SessionInfo?,
    storedCount: Int,
    style: MeasurementStyle,
    sync: SyncStatus,
    averages: com.example.linxlogger.stats.GlucoseAverages,
    chartHours: Int,
    onChartHours: (Int) -> Unit,
    chartHistory: List<Pair<Long, Double>> = emptyList(),
    modifier: Modifier = Modifier,
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    if (showAll) {
        BackHandler { showAll = false }
        Column(modifier = modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showAll = false }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("All readings — last 24 h (${readings.size})", style = MaterialTheme.typography.titleSmall)
            }
            HistoryList(readings = readings, modifier = Modifier.weight(1f))
        }
        return
    }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlucoseCard(readings = readings, session = session, style = style)
        ConnectionHint(state)
        // Chart by default; the top-right button switches to the list and back.
        var showList by rememberSaveable { mutableStateOf(false) }
        // Visible window: a range button (live, ending now) or a pinched / dragged window.
        var viewport by remember(chartHours) { mutableStateOf(ChartViewport.preset(chartHours)) }
        // Readings card right under the value: heading + range buttons + list toggle, then chart or list.
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(start = 14.dp, end = 2.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Chart: the five range buttons need the room, the card speaks for itself.
                if (showList) Text(
                    "Last 24 h (${readings.size}) · $storedCount stored",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                ) else Spacer(Modifier.weight(1f))
                if (!showList && readings.isNotEmpty()) {
                    if (!viewport.isLive) {
                        NowChip { viewport = ChartViewport(viewport.spanMs) }
                        Spacer(Modifier.width(6.dp))
                    }
                    RangeButtons(ChartViewport.activePreset(viewport)) { h ->
                        onChartHours(h)
                        viewport = ChartViewport.preset(h)
                    }
                }
                IconButton(onClick = { showList = !showList }) {
                    if (showList) Icon(painterResource(R.drawable.ic_show_chart), contentDescription = "Show chart")
                    else Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Show list")
                }
            }
            if (readings.isEmpty()) {
                Text(
                    "No readings yet",
                    Modifier.padding(start = 14.dp, bottom = 14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (showList) {
                ShortHistory(readings, onShowAll = { showAll = true })
            } else {
                GlucoseChart(
                    readings = readings,
                    older = chartHistory,
                    viewport = viewport,
                    onViewportChange = { viewport = it },
                    onReset = { viewport = ChartViewport.preset(chartHours) },
                    modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT),
                )
            }
        }
        AveragesCard(averages)
        TimeInRangeCard(averages)
        // Server status at the end of the page, under the chart / list.
        SyncLine(sync)
    }
}

/** 2 h · 8 h · 24 h · 7 d · 14 d segmented buttons; none highlighted after zooming / moving by hand. */
@Composable
private fun RangeButtons(active: Int?, onSelect: (Int) -> Unit) =
    SegmentedChoice(ChartViewport.PRESET_HOURS, active, ChartViewport::presetLabel, onSelect)

/** Shown when the chart was moved back in time: jumps back to the latest reading. */
@Composable
private fun NowChip(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
    ) {
        Text(
            "now ›",
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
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

/** One line under the value when readings aren't flowing — details live in Settings → Sensor. */
@Composable
private fun ConnectionHint(state: BleState) {
    val text = when (state) {
        is BleState.Ready -> return
        is BleState.Connecting, is BleState.DiscoveringServices, is BleState.Connected -> "Connecting to the sensor…"
        is BleState.WaitingForSensor -> "Waiting for the Linx app to reconnect to the sensor"
        is BleState.BluetoothOff -> "Bluetooth is off"
        is BleState.SessionEnded -> "Sensor session ended — see Settings → Sensor"
        is BleState.Disconnected -> "Not connected — connect in Settings → Sensor"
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
    // 15-minute change next to the value (null without a reading 13–17 min earlier, or severe).
    val delta = remember(readings) {
        com.example.linxlogger.stats.GlucoseDelta.of(readings.takeLast(30).map {
            com.example.linxlogger.stats.DeltaPoint(it.epochMillis, it.mmol, it.record.annunciation.isSevere)
        })
    }
    // Sensor time left, refreshed every 30 s ("3 hrs left" must tick over on time).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    val timeLeft = com.example.linxlogger.stats.SensorTimeLeft.of(session?.endsAtMillis, now)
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
                    // Sensor time left on its own line; bold in the full text colour in the last 24 h.
                    if (timeLeft != null) {
                        Text(
                            timeLeft.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (timeLeft.urgent) textColor else secondaryText,
                            fontWeight = if (timeLeft.urgent) FontWeight.Bold else null,
                        )
                    }
                }
                // Right edge: change over 15 min. Hidden on old data, like the trend arrow.
                if (!style.stale && delta != null) {
                    Spacer(Modifier.weight(1f))
                    ChangeIndicator(delta, textColor, secondaryText)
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
private fun historyRows(readings: List<GlucoseReading>): List<HistoryRow> {
    val gaps = CgmParser.findGaps(readings.map { it.record.timeOffsetMin }).associateBy { it.afterOffset }
    return buildList {
        for (r in readings.asReversed()) {
            // A gap "after" offset X sits just above X in a newest-first list
            gaps[r.record.timeOffsetMin]?.let { add(HistoryRow.Gap(it.missingMin, it.afterOffset)) }
            add(HistoryRow.Reading(r))
        }
    }
}

@Composable
private fun HistoryRowText(row: HistoryRow, fmt: SimpleDateFormat) {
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

/** The last [SHORT_LIST] readings inside the readings card (no lazy list), then "Show all". */
@Composable
private fun ShortHistory(readings: List<GlucoseReading>, onShowAll: () -> Unit) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val rows = remember(readings) {
        val all = historyRows(readings)
        var n = 0
        all.takeWhile { if (it is HistoryRow.Reading) ++n <= SHORT_LIST else n < SHORT_LIST }
    }
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        rows.forEach { HistoryRowText(it, fmt) }
        if (readings.size > SHORT_LIST) {
            TextButton(onClick = onShowAll, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Show all ${readings.size} readings ›")
            }
        }
    }
}

/** Full list (own screen behind "Show all"), lazy so 1 440 rows scroll smoothly. */
@Composable
fun HistoryList(readings: List<GlucoseReading>, modifier: Modifier = Modifier) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val rows = remember(readings) { historyRows(readings) }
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
            items(rows, key = { it.key }) { row -> HistoryRowText(row, fmt) }
        }
    }
}
