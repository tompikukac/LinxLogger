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
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.R
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import java.util.*

/** Fixed chart height on the scrolling Glucose tab (plan C, 2026-12-06; 170 → 255 dp, user 2026-12-17). */
private val CHART_HEIGHT = 255.dp
private val HEADER_ICON = 42.dp
/**
 * Landscape: what shares the first screen with the chart — page padding, slim value card (~84 dp), range-button
 * row, gaps. Visible height minus this = chart height (≥ 140 dp). Min/Avg/Max sit one short scroll below: on a
 * phone held sideways (~350 dp) there is no room for them too without a squashed chart (emulator, 2026-12-24).
 */
private val LANDSCAPE_CHROME = 164.dp

/** Min · Avg · Max follow the chart window this long after the last zoom / pan (user 2026-12-17). */
private const val STATS_SETTLE_MS = 1_000L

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
    /** Visible chart window, shared with [FullScreenChart] so the zoom survives switching (2026-12-24). */
    viewport: ChartViewport,
    onViewport: (ChartViewport) -> Unit,
    modifier: Modifier = Modifier,
    notes: List<com.example.linxlogger.notes.NoteRow> = emptyList(),
    onAddNote: (Long) -> Unit = {},
    onEditNote: (com.example.linxlogger.notes.NoteRow) -> Unit = {},
    /** Opens [FullScreenChart]; its button is the card's rightmost icon (user, 2026-12-24). */
    onFullScreen: () -> Unit = {},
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
    // Landscape (design E2, 2026-12-24): the value card shrinks to one slim row and the chart grows so value,
    // range buttons and chart fill the visible height; Min/Avg/Max, averages, time in range etc. scroll below.
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    BoxWithConstraints(modifier) {
    val chartHeight = if (landscape) (maxHeight - LANDSCAPE_CHROME).coerceAtLeast(140.dp) else CHART_HEIGHT
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = if (landscape) 8.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 12.dp)
    ) {
        GlucoseCard(readings = readings, session = session, style = style, compact = landscape)
        ConnectionHint(state, ui.pausedSince, session, readings.lastOrNull()?.epochMillis)
        // Chart by default; the top-right button switches to the list and back.
        var showList by rememberSaveable { mutableStateOf(false) }
        // Visible window: a range button (live, ending now) or a pinched / dragged window.
        // The chart is drawn through this layer too, so the share button can take a picture of it as shown.
        val chartLayer = rememberGraphicsLayer()
        val chartBackground = CardDefaults.cardColors().containerColor
        val captionColors = shareColors(chartBackground)
        val scope = rememberCoroutineScope()
        val context = androidx.compose.ui.platform.LocalContext.current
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
                    RangeButtons(ChartViewport.activePreset(viewport)) { h ->
                        onChartHours(h)
                        onViewport(ChartViewport.preset(h))
                    }
                }
                // 42 dp icon buttons: five range buttons + list + share + full screen must fit a ~384 dp phone.
                IconButton(onClick = { showList = !showList }, modifier = Modifier.size(HEADER_ICON)) {
                    if (showList) Icon(painterResource(R.drawable.ic_show_chart), contentDescription = "Show chart")
                    else Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Show list")
                }
                if (!showList && readings.isNotEmpty()) {
                    // Share a picture of the chart as shown (zoom, forecast, open popup), left of full screen.
                    IconButton(onClick = {
                        scope.launch { shareChart(context, chartLayer, viewport, readings, captionColors) }
                    }, modifier = Modifier.size(HEADER_ICON)) {
                        Icon(painterResource(R.drawable.ic_share), contentDescription = "Share chart as picture")
                    }
                    IconButton(onClick = onFullScreen, modifier = Modifier.size(HEADER_ICON)) {
                        Icon(painterResource(R.drawable.ic_fullscreen), contentDescription = "Full screen")
                    }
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
                Box {
                    GlucoseChart(
                        readings = readings,
                        older = chartHistory,
                        archive = ui.chartArchive,
                        oldestMs = ui.oldestReadingMs,
                        viewport = viewport,
                        onViewportChange = onViewport,
                        onReset = { onViewport(ChartViewport.preset(chartHours)) },
                        modifier = Modifier.fillMaxWidth().height(chartHeight).drawWithContent {
                            // Record into the layer (on the card colour, so the picture isn't transparent), then show it.
                            chartLayer.record {
                                drawRect(chartBackground)
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(chartLayer)
                        },
                        notes = notes,
                        onAddNote = onAddNote,
                        onEditNote = onEditNote,
                    )
                    // On the chart's top right, not in the header: with it there, the full-screen button
                    // no longer fitted on a phone (2026-12-24).
                    if (!viewport.isLive) {
                        Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 12.dp)) {
                            NowChip { onViewport(ChartViewport(viewport.spanMs)) }
                        }
                    }
                }
                // Recomputed 1 s after the window stops changing; meanwhile the last numbers stay.
                var settled by remember { mutableStateOf(viewport) }
                LaunchedEffect(viewport) {
                    kotlinx.coroutines.delay(STATS_SETTLE_MS)
                    settled = viewport
                }
                WindowStatsRow(readings, chartHistory, ui.chartArchive, settled)
            }
        }
        AveragesCard(averages)
        TimeInRangeCard(averages)
        // Server status at the end of the page, under the chart / list.
        SyncLine(sync)
    }
    }
}

/**
 * Under the chart: lowest, average and highest reading in the chart's window (raw readings, all the chart can
 * show — all sensors, beyond 14 days from the loaded part), each coloured like the chart line, and what the window covers.
 */
@Composable
private fun WindowStatsRow(readings: List<GlucoseReading>, older: List<Pair<Long, Double>>, archive: ChartArchive?, viewport: ChartViewport) {
    val all = remember(readings, older) { ChartMath.merge(readings.map { it.epochMillis to it.mmol }, older) }
    // Same "now" as the chart: moves on with each new reading (a live window then follows it).
    val nowMs = remember(readings) { maxOf(System.currentTimeMillis(), readings.lastOrNull()?.epochMillis ?: 0L) }
    val start = viewport.start(nowMs)
    // What the chart draws, up to now (scrolled back, the forecast strip shows readings after the end).
    val end = minOf(viewport.end(nowMs) + viewport.aheadMs, nowMs)
    // Beyond the 14 days the loaded buckets count too, with their own min / max / number of readings.
    val stats = remember(all, archive, start, end) { ChartMath.windowStats(all, start, end, archive) }
    val label = remember(start, end, viewport) {
        ChartMath.windowLabel(start, end, viewport.isLive, ChartViewport.activePreset(viewport), TimeZone.getDefault(), Locale.getDefault())
    }
    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            StatCell("Min", stats?.min, Alignment.Start, Modifier.weight(1f))
            StatCell("Avg", stats?.avg, Alignment.CenterHorizontally, Modifier.weight(1f))
            StatCell("Max", stats?.max, Alignment.End, Modifier.weight(1f))
        }
        Text(
            if (stats == null) "$label · no readings in view"
            else "$label · ${stats.count} ${if (stats.count == 1) "reading" else "readings"} in view",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

@Composable
private fun StatCell(label: String, value: Double?, align: Alignment.Horizontal, modifier: Modifier) {
    Column(modifier, horizontalAlignment = align) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value?.mmolText() ?: "—",
                fontSize = 24.sp, fontWeight = FontWeight.Bold,
                // Coloured by the displayed (rounded) value, like the card and the chart line.
                color = value?.let { lineColor(GlucoseRange.of(it.mmolText().toDouble())) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                " mmol/L", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

/** 2 h · 8 h · 24 h · 7 d · 14 d segmented buttons; none highlighted after zooming / moving by hand. */
@Composable
internal fun RangeButtons(active: Int?, onSelect: (Int) -> Unit) =
    SegmentedChoice(ChartViewport.PRESET_HOURS, active, ChartViewport::presetLabel, itemPadding = 8.dp, onSelect = onSelect)

/** Shown when the chart was moved back in time: jumps back to the latest reading. */
@Composable
internal fun NowChip(onClick: () -> Unit) {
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
