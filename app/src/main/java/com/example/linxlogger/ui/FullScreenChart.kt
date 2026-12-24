package com.example.linxlogger.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.linxlogger.R
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.notes.NoteRow

/**
 * The glucose chart on the whole screen (design C, 2026-12-24), opened by the chart card's rightmost button:
 * system bars hidden (a swipe from the edge shows them for a moment), the current value top left, the range
 * buttons and the exit button top right. Back or the exit button returns. Works in both orientations; the
 * range buttons share [chartHours] with the normal chart. Notes can be added / opened as on the normal chart.
 */
@Composable
fun FullScreenChart(
    ui: GlucoseUiState,
    style: MeasurementStyle,
    chartHours: Int,
    onChartHours: (Int) -> Unit,
    notes: List<NoteRow>,
    onAddNote: (Long) -> Unit,
    onEditNote: (NoteRow) -> Unit,
    snackbar: SnackbarHostState,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    HideSystemBars()
    val readings = ui.readings
    var viewport by remember(chartHours) { mutableStateOf(ChartViewport.preset(chartHours)) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                val ranges: @Composable () -> Unit = {
                    if (readings.isNotEmpty()) {
                        if (!viewport.isLive) {
                            NowChip { viewport = ChartViewport(viewport.spanMs) }
                            Spacer(Modifier.width(6.dp))
                        }
                        RangeButtons(ChartViewport.activePreset(viewport)) { h ->
                            onChartHours(h)
                            viewport = ChartViewport.preset(h)
                        }
                    }
                }
                // Wide (landscape): one row. Narrow (portrait): the range buttons get a row of their own.
                val wide = LocalConfiguration.current.screenWidthDp >= 600
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LatestValuePill(readings, style)
                    Spacer(Modifier.weight(1f))
                    if (wide) ranges()
                    IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_fullscreen_exit), contentDescription = "Exit full screen")
                    }
                }
                if (!wide) Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) { ranges() }
                if (readings.isEmpty()) {
                    Text(
                        "No readings yet",
                        Modifier.padding(8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    GlucoseChart(
                        readings = readings,
                        older = ui.chartHistory,
                        viewport = viewport,
                        onViewportChange = { viewport = it },
                        onReset = { viewport = ChartViewport.preset(chartHours) },
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(end = 8.dp),
                        notes = notes,
                        onAddNote = onAddNote,
                        onEditNote = onEditNote,
                    )
                }
            }
            // "Note deleted · Undo" from the note sheet, which also opens over this screen.
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** "9.4 ↗ mmol/L · 2 min ago" on the range colour, like a small value card. */
@Composable
private fun LatestValuePill(readings: List<GlucoseReading>, style: MeasurementStyle) {
    val latest = readings.lastOrNull()
    val trend = remember(readings) {
        Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
    }
    val cardColor = style.container ?: MaterialTheme.colorScheme.surfaceContainerHighest
    val textColor = style.content ?: MaterialTheme.colorScheme.onSurface
    Surface(color = cardColor, shape = RoundedCornerShape(12.dp)) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (latest == null) {
                Text("— mmol/L", color = textColor, style = MaterialTheme.typography.titleMedium)
            } else {
                Text(latest.mmol.mmolText(), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = textColor)
                if (!style.stale) TrendArrow(trend, textColor, size = 22.dp)
                Text(
                    "mmol/L · " + if (style.ageMin == 0L) "just now" else "${style.ageMin} min ago",
                    style = MaterialTheme.typography.labelMedium,
                    color = lerp(cardColor, textColor, 0.72f),
                )
            }
        }
    }
}

/** Hides the status and navigation bars while shown; an edge swipe brings them back for a moment. */
@Composable
private fun HideSystemBars() {
    val view = LocalView.current
    if (view.isInEditMode) return
    // The dark page is behind the bars when they flash in: light icons.
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
    }
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
