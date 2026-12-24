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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.linxlogger.R
import com.example.linxlogger.notes.NoteRow

/**
 * The glucose chart on the whole screen (design C, 2026-12-24), opened by the chart card's rightmost button:
 * system bars hidden (a swipe from the edge shows them for a moment), the value card (slim form) top left, the range
 * buttons and the exit button top right. Back or the exit button returns. Works in both orientations; the
 * range buttons and the zoomed / moved window are shared with the normal chart. Notes can be added / opened as on the normal chart.
 */
@Composable
fun FullScreenChart(
    ui: GlucoseUiState,
    style: MeasurementStyle,
    chartHours: Int,
    onChartHours: (Int) -> Unit,
    viewport: ChartViewport,
    onViewport: (ChartViewport) -> Unit,
    notes: List<NoteRow>,
    onAddNote: (Long) -> Unit,
    onEditNote: (NoteRow) -> Unit,
    snackbar: SnackbarHostState,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    HideSystemBars()
    val readings = ui.readings
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                val ranges: @Composable () -> Unit = {
                    if (readings.isNotEmpty()) {
                        if (!viewport.isLive) {
                            NowChip { onViewport(ChartViewport(viewport.spanMs)) }
                            Spacer(Modifier.width(6.dp))
                        }
                        RangeButtons(ChartViewport.activePreset(viewport)) { h ->
                            onChartHours(h)
                            onViewport(ChartViewport.preset(h))
                        }
                    }
                }
                // Wide (landscape): one row. Narrow (portrait): the range buttons get a row of their own.
                val wide = LocalConfiguration.current.screenWidthDp >= 600
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The value card in its slim form: big value, arrow, age, 15-min change (2026-12-24).
                    GlucoseCard(readings, ui.session, style, compact = true, fillWidth = false)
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
                        onViewportChange = onViewport,
                        onReset = { onViewport(ChartViewport.preset(chartHours)) },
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
