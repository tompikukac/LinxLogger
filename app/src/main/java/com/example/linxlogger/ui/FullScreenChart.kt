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
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithContent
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
 * The glucose chart on the whole screen (design C, 2026-12-24), opened by the chart card's rightmost button or by
 * turning the phone sideways: system bars hidden (a swipe from the edge shows them for a moment), the chart from
 * the very top to the bottom, the range buttons floating over its top left, share and exit buttons over its top right ("now ›"
 * under them after moving back in time). No value card (user, same day: the chart gets the height). Back or the
 * exit button returns. The range buttons and the zoomed / moved window are shared with the normal chart. Notes
 * can be added / opened as on the normal chart.
 */
@Composable
fun FullScreenChart(
    ui: GlucoseUiState,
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
    // The chart is drawn through this layer too, so the share button can take a picture of it as shown
    // (the floating buttons are outside it and stay out of the picture).
    val chartLayer = rememberGraphicsLayer()
    val background = MaterialTheme.colorScheme.background
    val captionColors = shareColors(background)
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            if (readings.isEmpty()) {
                Text(
                    "No readings yet",
                    Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                GlucoseChart(
                    readings = readings,
                    older = ui.chartHistory,
                    archive = ui.chartArchive,
                    oldestMs = ui.oldestReadingMs,
                    viewport = viewport,
                    onViewportChange = onViewport,
                    onReset = { onViewport(ChartViewport.preset(chartHours)) },
                    modifier = Modifier.fillMaxSize().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)
                        .drawWithContent {
                            chartLayer.record {
                                drawRect(background)
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(chartLayer)
                        },
                    notes = notes,
                    onAddNote = onAddNote,
                    onEditNote = onEditNote,
                )
            }
            // Range buttons over the chart's top left, just right of the value axis (user, 2026-12-24) …
            if (readings.isNotEmpty()) {
                Box(Modifier.align(Alignment.TopStart).padding(start = 44.dp, top = 8.dp)) {
                    RangeButtons(ChartViewport.activePreset(viewport)) { h ->
                        onChartHours(h)
                        onViewport(ChartViewport.preset(h))
                    }
                }
            }
            // … share + exit buttons top right, "now ›" under them after moving back in time.
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row {
                    if (readings.isNotEmpty()) {
                        IconButton(onClick = { scope.launch { shareChart(context, chartLayer, viewport, readings, captionColors) } }) {
                            Icon(painterResource(R.drawable.ic_share), contentDescription = "Share chart as picture")
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_fullscreen_exit), contentDescription = "Exit full screen")
                    }
                }
                if (readings.isNotEmpty() && !viewport.isLive) {
                    Box(Modifier.padding(end = 8.dp)) { NowChip { onViewport(ChartViewport(viewport.spanMs)) } }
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
