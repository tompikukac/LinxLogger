package com.example.linxlogger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.linxlogger.R
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import java.util.*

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
    ui: GlucoseUiState,
    style: MeasurementStyle,
    chartHours: Int,
    onChartHours: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (state, readings, session, storedCount, sync, averages, chartHistory) = ui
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
        ConnectionHint(state, ui.pausedSince, session, readings.lastOrNull()?.epochMillis)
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
private fun ConnectionHint(state: BleState, pausedSince: Long?, session: SessionInfo?, lastReadingMillis: Long?) {
    // M17: paused is a calm state, not an error.
    if (pausedSince != null) {
        Text(
            "Paused — no sensor since ${pausedDate(pausedSince)}. Resumes when you open the app " +
                "after the Linx app has connected a new sensor.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    // A new sensor: not started yet / warming up — expected, not an error (2026-12-10).
    val now = System.currentTimeMillis()
    val calm = when {
        state is BleState.SensorNotStarted -> SensorPhase.NOT_STARTED_TEXT
        session != null && SensorPhase.isWarmingUp(state, session, lastReadingMillis, now) ->
            SensorPhase.warmUpText(session.start.epochMillis, now) +
                (if (now < session.start.epochMillis + SensorPhase.WARM_UP_MS) ". The Linx app's warm-up takes 1 hour." else "")
        else -> null
    }
    if (calm != null) {
        Text(calm, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val text = when (state) {
        is BleState.Ready, is BleState.SensorNotStarted -> return
        is BleState.Connecting, is BleState.DiscoveringServices, is BleState.Connected -> "Connecting to the sensor…"
        is BleState.WaitingForSensor -> "Waiting for the Linx app to reconnect to the sensor"
        is BleState.BluetoothOff -> "Bluetooth is off"
        is BleState.SessionEnded -> "Sensor session ended — see Settings → Sensor"
        is BleState.Disconnected -> "Not connected — connect in Settings → Sensor"
        is BleState.Error -> "Error: ${state.message}"
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}
