package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ui.theme.LineHigh
import com.example.linxlogger.ui.theme.LineInRange
import com.example.linxlogger.ui.theme.LineUpper
import com.example.linxlogger.ui.theme.LineLow
import com.example.linxlogger.ui.theme.LineVeryHigh
import com.example.linxlogger.ui.theme.LineVeryLow
import com.example.linxlogger.ui.theme.TargetBand
import com.example.linxlogger.ui.theme.Card
import com.example.linxlogger.ui.theme.CardHigh
import com.example.linxlogger.ui.theme.Mauve
import com.example.linxlogger.ui.theme.OnMauve
import com.example.linxlogger.ui.theme.Outline
import com.example.linxlogger.ui.theme.ForecastBand
import com.example.linxlogger.ui.theme.ForecastLine
import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseForecast
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import com.example.linxlogger.notes.NoteRow
import com.example.linxlogger.notes.NoteCategory
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The chart line's colour per range (also Min · Avg · Max under the chart). */
internal fun lineColor(range: GlucoseRange) = when (range) {
    GlucoseRange.VERY_LOW -> LineVeryLow
    GlucoseRange.LOW -> LineLow
    GlucoseRange.IN_RANGE -> LineInRange
    GlucoseRange.UPPER -> LineUpper
    GlucoseRange.HIGH -> LineHigh
    GlucoseRange.VERY_HIGH -> LineVeryHigh
}

/** Space left of the plot (card padding + y labels) and right of it, in dp — used by the gestures. */
private const val PLOT_LEFT_DP = 12 + 28
private const val PLOT_RIGHT_DP = 12

/**
 * Glucose line chart (mmol/L) of [viewport] within the last 14 days, target range shaded, line
 * coloured by range. Pinch to zoom (1 h – 14 d), drag sideways to move back in time, double-tap to
 * reset — vertical drags are left to the page's scrolling. A tap (no movement) shows the reading
 * closest in time in a small popup; tapping it again, into a gap or double-tapping hides it.
 * Notes (2026-12-17, sketches 1–4): a round "+" next to that popup adds a note at the reading's time
 * ([onAddNote]); each note is a marker under the plot with a dashed line (close ones share a marker with a count),
 * a tap on it shows the note(s), a tap on a note opens it ([onEditNote]).
 */
@Composable
fun GlucoseChart(
    readings: List<GlucoseReading>,
    /** Readings older than [readings] (last 14 days, all sensors) for the 7 d / 14 d windows. */
    older: List<Pair<Long, Double>>,
    /** Readings beyond the 14 days, loaded for the window shown (2026-12-30); null = none. */
    archive: ChartArchive?,
    /** Oldest stored reading: how far back the chart can be moved (null = 14 days). */
    oldestMs: Long?,
    viewport: ChartViewport,
    onViewportChange: (ChartViewport) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    notes: List<NoteRow> = emptyList(),
    onAddNote: (Long) -> Unit = {},
    onEditNote: (NoteRow) -> Unit = {},
) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val bandColor = TargetBand.copy(alpha = 0.14f)
    val upperBandColor = TargetBand.copy(alpha = 0.07f)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dayFmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("d MMM", Locale.getDefault()) }
    // Day tags (zoomed in to ≤ 1 day): "‹ 12.06 Sat" at the left edge, "12.07 Sun ›" at midnight.
    val tagDateFmt = remember { SimpleDateFormat("MM.dd", Locale.getDefault()) }
    val tagStyle = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    val tagBg = MaterialTheme.colorScheme.background.copy(alpha = 0.85f)
    val dividerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)

    // "Now" moves on whenever a new reading arrives (once a minute).
    val nowMs = remember(readings) { maxOf(System.currentTimeMillis(), readings.lastOrNull()?.epochMillis ?: 0L) }
    val endMs = viewport.end(nowMs)
    val startMs = viewport.start(nowMs)
    val spanMs = viewport.spanMs
    // Drawn window: the viewport plus the forecast strip on the right.
    val drawEndMs = endMs + viewport.aheadMs
    val drawSpanMs = spanMs + viewport.aheadMs
    // Re-checked every 30 s, so a forecast disappears once the latest reading gets old.
    val clockMs by produceState(System.currentTimeMillis()) {
        while (true) { delay(30_000L); value = System.currentTimeMillis() }
    }
    val forecast = remember(readings, clockMs / 30_000L) {
        GlucoseForecast.of(
            readings.takeLast(40).map { DeltaPoint(it.epochMillis, it.mmol, it.record.annunciation.isSevere) },
            System.currentTimeMillis(),
        )
    }
    val all = remember(readings, older, archive) { ChartMath.merge(readings.map { it.epochMillis to it.mmol }, older, archive) }
    val margin = ChartMath.MAX_JOIN_GAP_MS
    val multiDay = ChartViewport.isMultiDay(spanMs)
    // Older than 90 days only hourly rows are left (M9): a window reaching there is drawn hourly throughout.
    val hourly = archive?.hourlyUntilMs?.let { startMs < it } == true
    val bucketMs = if (hourly) ChartViewport.HOUR_MS else ChartMath.downsampleBucketMs(spanMs)
    // Up to the drawn right edge, not the viewport's end: moved back in time, the strip that holds the forecast
    // at "now" shows real readings (they were cut off there before, user 2026-12-25).
    val points = remember(all, startMs, drawEndMs, bucketMs) {
        ChartMath.downsample(all.filter { it.first in (startMs - margin)..(drawEndMs + margin) }, bucketMs)
    }
    // Averaged points sit one bucket apart: join neighbouring buckets, break only at real gaps.
    val maxGap = ChartMath.MAX_JOIN_GAP_MS + 2 * bucketMs
    // Y axis over the last day (or the whole multi-day window), so it doesn't jump while zooming / moving within a day
    // and an old high from last week doesn't squeeze today's 24 h view — widened by what's in view, so a high or low
    // further back isn't cut off (2026-12-30).
    val yFrom = nowMs - maxOf(spanMs, 24 * ChartViewport.HOUR_MS)
    val dayRange = remember(all, yFrom / ChartViewport.HOUR_MS) { ChartMath.yRange(all.filter { it.first >= yFrom }.map { it.second }) }
    val viewRange = remember(points) { ChartMath.yRange(points.map { it.second }) }
    val yLo = minOf(dayRange.first, viewRange.first)
    val yHi = maxOf(dayRange.second, viewRange.second)
    val runs = remember(points, maxGap) { ChartMath.segments(points, maxGap).flatMap { ChartMath.rangeRuns(it) } }
    val showDots = spanMs <= 3 * ChartViewport.HOUR_MS

    val currentViewport by rememberUpdatedState(viewport)
    val currentNow by rememberUpdatedState(nowMs)
    val currentOldest by rememberUpdatedState(oldestMs)
    val change by rememberUpdatedState(onViewportChange)
    val reset by rememberUpdatedState(onReset)
    val currentAll by rememberUpdatedState(all)
    val currentStart by rememberUpdatedState(startMs)
    val currentSpan by rememberUpdatedState(spanMs)
    val currentDrawSpan by rememberUpdatedState(drawSpanMs)
    // Tapped reading (its time); follows the line while dragging/zooming, hidden when out of view.
    var selectedMs by remember { mutableStateOf<Long?>(null) }
    val selected = selectedMs?.let { ChartMath.nearest(all, it, 0) }?.takeIf { it.first in startMs..drawEndMs }
    val popupStyle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold)
    val forecastStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ForecastLine)
    val popupTimeStyle = TextStyle(fontSize = 11.sp)
    val markerColor = MaterialTheme.colorScheme.onSurface
    // Notes: the open marker (its notes' ids) and where things were drawn last, for the taps.
    var openNotes by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val hits = remember { NoteHits() }
    val iconPainters = NoteCategory.entries.associateWith { rememberVectorPainter(NoteIcons.of(it)) }
    val plainPainter = rememberVectorPainter(NoteIcons.plain)
    val currentNotes by rememberUpdatedState(notes)
    val addNote by rememberUpdatedState(onAddNote)
    val editNote by rememberUpdatedState(onEditNote)
    val noteSmall = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val noteText = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    val noteEdit = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Mauve)

    // No card of its own: it sits in the readings card with its buttons (GlucoseScreen).
    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { selectedMs = null; reset() },
                        onTap = { tap ->
                            // Note parts first (drawn in the padded area: shift by the padding).
                            val pad = 12.dp.toPx()
                            val pos = tap - Offset(pad, pad)
                            hits.plus?.let { p ->
                                if ((pos - p).getDistance() <= 24.dp.toPx()) {
                                    selectedMs?.let { addNote(it) }; selectedMs = null; return@detectTapGestures
                                }
                            }
                            hits.rows.firstOrNull { it.first.contains(pos) }?.let { (_, row) ->
                                openNotes = emptySet(); editNote(row); return@detectTapGestures
                            }
                            hits.markers.firstOrNull { (x, _) -> abs(pos.x - x) <= 16.dp.toPx() && abs(pos.y - hits.markerY) <= 16.dp.toPx() }?.let { (_, ids) ->
                                openNotes = if (openNotes == ids) emptySet() else ids
                                selectedMs = null; return@detectTapGestures
                            }
                            openNotes = emptySet()
                            val left = PLOT_LEFT_DP.dp.toPx()
                            val plotW = (size.width - left - PLOT_RIGHT_DP.dp.toPx()).coerceAtLeast(1f)
                            // PLOT_LEFT_DP already includes the padding: measure from the raw tap.
                            val frac = (tap.x - left) / plotW
                            val hit = if (frac !in 0f..1f) null else {
                                val t = currentStart + (frac * currentDrawSpan).toLong()
                                // Within ~24 dp of the finger, at least 1½ min (one reading either side).
                                val tolerance = maxOf((24.dp.toPx() / plotW * currentDrawSpan).toLong(), 90_000L)
                                ChartMath.nearest(currentAll, t, tolerance)
                            }
                            selectedMs = if (hit == null || hit.first == selectedMs) null else hit.first
                        },
                    )
                }
                .pointerInput(Unit) {
                    val left = PLOT_LEFT_DP.dp.toPx()
                    val right = PLOT_RIGHT_DP.dp.toPx()
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // 0 undecided · 1 drag sideways · 2 pinch · -1 left to the page scroll
                        var mode = 0
                        var drag = Offset.Zero
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            if (mode == 0 && event.changes.any { it.isConsumed }) mode = -1
                            if (mode == -1) continue
                            if (event.changes.count { it.pressed } >= 2) mode = 2
                            val plotW = (size.width - left - right).coerceAtLeast(1f)
                            // The plot shows the span plus the forecast strip: screen share → share of the span.
                            val perSpan = currentDrawSpan.toDouble() / currentSpan
                            when (mode) {
                                0 -> {
                                    drag += event.calculatePan()
                                    if (abs(drag.x) > slop && abs(drag.x) > abs(drag.y)) mode = 1
                                    else if (abs(drag.y) > slop) mode = -1
                                }
                                1 -> {
                                    val dx = event.calculatePan().x
                                    change(ChartViewport.transform(currentViewport, 1.0, 0.5, -dx / plotW * perSpan, currentNow, currentOldest))
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                2 -> {
                                    val zoom = event.calculateZoom().toDouble()
                                    val pan = event.calculatePan().x
                                    val focus = ((event.calculateCentroid(useCurrent = true).x - left) / plotW * perSpan).coerceIn(0.0, 1.0)
                                    change(ChartViewport.transform(currentViewport, zoom, focus, -pan / plotW * perSpan, currentNow, currentOldest))
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        }
                    }
                }
                .padding(12.dp)
        ) {
            val leftGutter = 28.dp.toPx()
            val bottomGutter = 18.dp.toPx()
            // Note markers get a row of their own between the plot and the time labels (2026-12-24: at the top
            // the full-screen range buttons covered them; inside the plot they would hide low readings).
            // Only once there are notes at all, so the plot doesn't change height as you scroll.
            val noteRow = if (notes.isNotEmpty()) NOTE_ROW_DP.dp.toPx() else 0f
            val plotW = size.width - leftGutter
            val plotH = size.height - bottomGutter - noteRow
            fun x(t: Long) = leftGutter + (t - startMs).toFloat() / drawSpanMs * plotW
            fun y(v: Double) = ((yHi - v) / (yHi - yLo)).toFloat() * plotH

            // Target range: tight range 3.9–7.8 stronger, 7.8–10.0 lighter.
            drawRect(
                color = bandColor,
                topLeft = Offset(leftGutter, y(ChartMath.TIGHT_HIGH)),
                size = Size(plotW, y(ChartMath.TARGET_LOW) - y(ChartMath.TIGHT_HIGH))
            )
            drawRect(
                color = upperBandColor,
                topLeft = Offset(leftGutter, y(ChartMath.TARGET_HIGH)),
                size = Size(plotW, y(ChartMath.TIGHT_HIGH) - y(ChartMath.TARGET_HIGH))
            )

            // Horizontal grid + mmol/L labels.
            for (v in ChartMath.yTicks(yLo, yHi)) {
                val yy = y(v.toDouble())
                drawLine(gridColor, Offset(leftGutter, yy), Offset(size.width, yy), strokeWidth = 1f)
                val label = textMeasurer.measure(v.toString(), labelStyle)
                drawText(label, topLeft = Offset(leftGutter - label.size.width - 6.dp.toPx(), yy - label.size.height / 2f))
            }

            // Vertical grid + time labels (step depends on the window); a label that would be cut
            // off at the edges or overlap its neighbour is left out (its grid line stays).
            var lastLabelRight = Float.NEGATIVE_INFINITY
            for (t in ChartMath.timeTicksMinutes(startMs, drawEndMs, ChartViewport.tickStepMinutes(spanMs))) {
                val xx = x(t)
                drawLine(gridColor, Offset(xx, 0f), Offset(xx, plotH), strokeWidth = 1f)
                // Whole-day steps: the day's name in the middle of the day (weekday up to 8 days, else date).
                val dayStep = ChartViewport.tickStepMinutes(spanMs) >= 1440
                val text = when {
                    !dayStep -> timeFmt.format(Date(t))
                    spanMs <= 8 * 24 * ChartViewport.HOUR_MS -> dayFmt.format(Date(t))
                    else -> dateFmt.format(Date(t))
                }
                val label = textMeasurer.measure(text, labelStyle)
                val lx = (if (dayStep) x(t + 12 * ChartViewport.HOUR_MS) else xx) - label.size.width / 2f
                val fits = lx >= leftGutter - 4.dp.toPx() && lx + label.size.width <= size.width &&
                    lx >= lastLabelRight + 4.dp.toPx()
                if (!fits) continue
                drawText(label, topLeft = Offset(lx, plotH + noteRow + 3.dp.toPx()))
                lastLabelRight = lx + label.size.width
            }

            clipRect(left = leftGutter, top = 0f, right = size.width, bottom = plotH) {
                // Glucose line, broken at gaps, coloured by range (colour changes exactly at the boundary).
                val stroke = Stroke(width = (if (multiDay) 1.5 else 2.5).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                for ((range, run) in runs) {
                    val color = lineColor(range)
                    if (run.size == 1) {
                        drawCircle(color, radius = 2.dp.toPx(), center = Offset(x(run[0].first), y(run[0].second)))
                        continue
                    }
                    val path = Path().apply {
                        moveTo(x(run[0].first), y(run[0].second))
                        for (p in run.drop(1)) lineTo(x(p.first), y(p.second))
                    }
                    drawPath(path, color, style = stroke)
                }
                // Zoomed in (≤ 3 h): every reading as a small dot on the line (1.5 dp since
                // 2026-12-24, option 3 — 3 dp dots merged into a thick beaded line).
                if (showDots) for ((t, v) in points) {
                    drawCircle(lineColor(GlucoseRange.of(v)), radius = 1.5.dp.toPx(), center = Offset(x(t), y(v)))
                }
                // Forecast (design B): "now" line, then the next 30 min as a dashed line in a widening band.
                if (viewport.isLive) {
                    val nx = x(nowMs)
                    drawLine(Outline, Offset(nx, 0f), Offset(nx, plotH), strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
                }
                forecast?.let { f ->
                    val band = Path().apply {
                        moveTo(x(f[0].epochMillis), y(f[0].mmol + f[0].spread))
                        for (p in f.drop(1)) lineTo(x(p.epochMillis), y(p.mmol + p.spread))
                        for (p in f.asReversed()) lineTo(x(p.epochMillis), y(p.mmol - p.spread))
                        close()
                    }
                    drawPath(band, ForecastBand)
                    val line = Path().apply {
                        moveTo(x(f[0].epochMillis), y(f[0].mmol))
                        for (p in f.drop(1)) lineTo(x(p.epochMillis), y(p.mmol))
                    }
                    drawPath(line, ForecastLine, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
                    // "≈ 10.6 at 14:45" for the last minute in view, zoomed in to 8 h or less.
                    val shown = f.lastOrNull { it.epochMillis <= drawEndMs }
                    if (shown != null && spanMs <= 8 * ChartViewport.HOUR_MS && shown.epochMillis - f[0].epochMillis >= 10 * 60_000L) {
                        val label = textMeasurer.measure("≈ %.1f at %s".format(shown.mmol, timeFmt.format(Date(shown.epochMillis))), forecastStyle)
                        val rising = shown.mmol >= f[0].mmol
                        val gap = 6.dp.toPx()
                        val ly = (if (rising) y(shown.mmol + shown.spread) - gap - label.size.height else y(shown.mmol - shown.spread) + gap)
                            .coerceIn(0f, plotH - label.size.height)
                        drawText(label, topLeft = Offset(size.width - label.size.width - 2.dp.toPx(), ly))
                    }
                }
                // Latest reading highlighted in its range colour.
                all.lastOrNull()?.let { (t, v) ->
                    drawCircle(lineColor(GlucoseRange.of(v)), radius = 5.dp.toPx(), center = Offset(x(t), y(v)))
                }
            
                // Which day is on screen (2026-12-07, sketch B): dashed line + tag at each midnight,
                // the first day's tag at the left edge. Multi-day windows have day labels on the axis.
                if (!multiDay) {
                    val pad = 4.dp.toPx()
                    val tagTop = 2.dp.toPx()
                    fun tag(text: String, left: Float): Float {
                        val m = textMeasurer.measure(text, tagStyle)
                        val w = m.size.width + 2 * pad
                        drawRoundRect(tagBg, Offset(left, tagTop), Size(w, m.size.height + 2f), CornerRadius(4.dp.toPx()))
                        drawText(m, topLeft = Offset(left + pad, tagTop + 1f))
                        return left + w
                    }
                    val mids = ChartMath.midnights(startMs, drawEndMs)
                    val leftText = "‹ " + tagDateFmt.format(Date(startMs)) +
                        (if (mids.isEmpty()) " " + dayFmt.format(Date(startMs)) else "")
                    val leftW = textMeasurer.measure(leftText, tagStyle).size.width + 2 * pad
                    var leftShown = false
                    for ((i, t) in mids.withIndex()) {
                        val xx = x(t)
                        drawLine(dividerColor, Offset(xx, 0f), Offset(xx, plotH), strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                        val text = tagDateFmt.format(Date(t)) + " " + dayFmt.format(Date(t)) + " ›"
                        val w = textMeasurer.measure(text, tagStyle).size.width + 2 * pad
                        // The first day's tag only if it doesn't run into the midnight's line.
                        if (i == 0 && xx - leftGutter >= leftW + 2 * pad) { tag(leftText, leftGutter + pad); leftShown = true }
                        // A new day that starts too close to the right edge stays untagged (line only).
                        if (xx + 3.dp.toPx() + w <= size.width) tag(text, xx + 3.dp.toPx())
                    }
                    if (mids.isEmpty() && !leftShown) tag(leftText, leftGutter + pad)
                }
            }

            // Tapped reading: marker line + ring, popup with value and time above the point
            // (below it when there's no room), kept inside the chart.
            // Notes: a marker under the plot with a dashed line up; close ones (< 18 dp apart) share one, with a count.
            hits.markers = emptyList(); hits.rows = emptyList(); hits.plus = null
            val visibleNotes = notes.filter { it.note.epochMillis in startMs..drawEndMs }.sortedBy { it.note.epochMillis }
            val groups = mutableListOf<MutableList<NoteRow>>()
            for (n in visibleNotes) {
                val last = groups.lastOrNull()
                if (last != null && x(n.note.epochMillis) - x(last.first().note.epochMillis) < 18.dp.toPx()) last += n else groups += mutableListOf(n)
            }
            val markerY = plotH + noteRow / 2f
            hits.markerY = markerY
            for (g in groups) {
                val mx = g.sumOf { x(it.note.epochMillis).toDouble() }.toFloat() / g.size
                drawLine(Mauve.copy(alpha = 0.55f), Offset(mx, 0f), Offset(mx, markerY - 10.dp.toPx()), strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                drawCircle(Mauve, radius = 10.dp.toPx(), center = Offset(mx, markerY))
                if (g.size == 1) {
                    // the category's icon (a small page for a note without one)
                    val painter = NoteCategory.of(g[0].note.category)?.let { iconPainters.getValue(it) } ?: plainPainter
                    val s = 14.dp.toPx()
                    translate(mx - s / 2, markerY - s / 2) { with(painter) { draw(Size(s, s), colorFilter = ColorFilter.tint(OnMauve)) } }
                } else {
                    val c = textMeasurer.measure(g.size.toString(), TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = OnMauve))
                    drawText(c, topLeft = Offset(mx - c.size.width / 2f, markerY - c.size.height / 2f))
                }
                hits.markers += mx to g.map { it.note.id }.toSet()
            }
            // The open marker's notes: time · value, the text (2 lines), "Edit" — each row opens its note.
            groups.firstOrNull { g -> g.map { it.note.id }.toSet() == openNotes }?.let { g ->
                val pad = 10.dp.toPx(); val w = minOf(240.dp.toPx(), size.width - leftGutter)
                val textW = (w - 2 * pad - 34.dp.toPx()).toInt()
                val shown = g.take(4)
                val measured = shown.map { row ->
                    val head = noteTimeLabel(row.note.epochMillis, nowMs) + (row.mmol?.let { " · ${it.mmolText()} mmol/L" } ?: "")
                    Triple(row, textMeasurer.measure(head, noteSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = textW + 34.dp.toPx().toInt())),
                        textMeasurer.measure(noteSummary(row.note), noteText, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            constraints = androidx.compose.ui.unit.Constraints(maxWidth = textW)))
                }
                val more = if (g.size > shown.size) textMeasurer.measure("+${g.size - shown.size} more in Notes", noteSmall) else null
                val edit = textMeasurer.measure("Edit", noteEdit)
                val gap = 8.dp.toPx()
                val h = measured.sumOf { (_, a, b) -> (a.size.height + b.size.height).toDouble() }.toFloat() +
                    gap * (measured.size - 1) + 2 * pad + (more?.let { it.size.height + gap } ?: 0f)
                val mx = hits.markers.first { it.second == openNotes }.first
                val bx = (mx - w / 2).coerceIn(leftGutter, size.width - w)
                val by = (markerY - 16.dp.toPx() - h).coerceAtLeast(0f)   // above its marker
                drawRoundRect(CardHigh, Offset(bx, by), Size(w, h), CornerRadius(8.dp.toPx()))
                drawRoundRect(Mauve, Offset(bx, by), Size(w, h), CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx()))
                var yy = by + pad
                val rows = mutableListOf<Pair<androidx.compose.ui.geometry.Rect, NoteRow>>()
                for ((row, head, body) in measured) {
                    drawText(head, topLeft = Offset(bx + pad, yy))
                    drawText(body, topLeft = Offset(bx + pad, yy + head.size.height))
                    drawText(edit, topLeft = Offset(bx + w - pad - edit.size.width, yy + head.size.height))
                    val rowH = head.size.height + body.size.height
                    rows += androidx.compose.ui.geometry.Rect(bx, yy - gap / 2, bx + w, yy + rowH + gap / 2) to row
                    yy += rowH + gap
                }
                more?.let { drawText(it, topLeft = Offset(bx + pad, yy)) }
                hits.rows = rows
            }

            selected?.let { (t, v) ->
                val px = x(t); val py = y(v).coerceIn(0f, plotH)
                val range = GlucoseRange.of(v)
                drawLine(markerColor.copy(alpha = 0.5f), Offset(px, 0f), Offset(px, plotH), strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx())))
                drawCircle(markerColor, radius = 6.dp.toPx(), center = Offset(px, py))
                drawCircle(lineColor(range), radius = 4.5.dp.toPx(), center = Offset(px, py))

                val fg = onRangeColor(range)
                val value = textMeasurer.measure(v.mmolText() + " mmol/L", popupStyle.copy(color = fg))
                val sameDay = tagDateFmt.format(Date(t)) == tagDateFmt.format(Date(nowMs))
                val whenText = (if (sameDay) "" else tagDateFmt.format(Date(t)) + " " + dayFmt.format(Date(t)) + " ") + timeFmt.format(Date(t))
                val time = textMeasurer.measure(whenText, popupTimeStyle.copy(color = fg))
                val pad = 6.dp.toPx(); val gap = 10.dp.toPx()
                val w = maxOf(value.size.width, time.size.width) + 2 * pad
                val h = value.size.height + time.size.height + 2 * pad
                val bx = (px - w / 2).coerceIn(leftGutter, size.width - w)
                val by = if (py - gap - h >= 0f) py - gap - h else (py + gap).coerceAtMost(plotH - h)
                drawRoundRect(rangeColor(range), Offset(bx, by), Size(w, h), CornerRadius(6.dp.toPx()))
                drawText(value, topLeft = Offset(bx + (w - value.size.width) / 2, by + pad))
                drawText(time, topLeft = Offset(bx + (w - time.size.width) / 2, by + pad + value.size.height))
                // "+" = new note at this reading's time: left of the popup, right of it at the left edge.
                val r = 17.dp.toPx(); val g = 6.dp.toPx()
                val cx = if (bx - g - 2 * r >= leftGutter) bx - g - r else bx + w + g + r
                val cy = by + h / 2
                drawCircle(Mauve, radius = r, center = Offset(cx, cy))
                drawCircle(Card, radius = r, center = Offset(cx, cy), style = Stroke(2.dp.toPx()))
                val arm = 7.dp.toPx(); val sw = 2.6.dp.toPx()
                drawLine(OnMauve, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(OnMauve, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = sw, cap = StrokeCap.Round)
                hits.plus = Offset(cx, cy)
            }
        }
    }
}

/** Where the chart drew its note parts (plain holder, written while drawing, read by the tap handler). */
private class NoteHits {
    var plus: Offset? = null
    /** Centre line of the note markers (under the plot). */
    var markerY = 0f
    var markers: List<Pair<Float, Set<Long>>> = emptyList()
    var rows: List<Pair<androidx.compose.ui.geometry.Rect, NoteRow>> = emptyList()
}

/** Height of the note-marker row under the plot (markers are 20 dp circles). */
private const val NOTE_ROW_DP = 24
