package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun lineColor(range: GlucoseRange) = when (range) {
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
 * reset — vertical drags are left to the page's scrolling.
 */
@Composable
fun GlucoseChart(
    readings: List<GlucoseReading>,
    /** Readings older than [readings] (last 14 days, all sensors) for the 7 d / 14 d windows. */
    older: List<Pair<Long, Double>>,
    viewport: ChartViewport,
    onViewportChange: (ChartViewport) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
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
    val all = remember(readings, older) {
        val recent = readings.map { it.epochMillis to it.mmol }
        val first = recent.firstOrNull()?.first ?: Long.MAX_VALUE
        older.filter { it.first < first } + recent
    }
    // Y axis over the last day (or the whole multi-day window), so it doesn't jump while zooming /
    // moving within a day, and an old high from last week doesn't squeeze today's 24 h view.
    val yFrom = nowMs - maxOf(spanMs, 24 * ChartViewport.HOUR_MS)
    val (yLo, yHi) = remember(all, yFrom / ChartViewport.HOUR_MS) { ChartMath.yRange(all.filter { it.first >= yFrom }.map { it.second }) }
    val margin = ChartMath.MAX_JOIN_GAP_MS
    val multiDay = ChartViewport.isMultiDay(spanMs)
    val bucketMs = ChartMath.downsampleBucketMs(spanMs)
    val points = remember(all, startMs, endMs, bucketMs) {
        ChartMath.downsample(all.filter { it.first in (startMs - margin)..(endMs + margin) }, bucketMs)
    }
    // Averaged points sit one bucket apart: join neighbouring buckets, break only at real gaps.
    val maxGap = ChartMath.MAX_JOIN_GAP_MS + 2 * bucketMs
    val runs = remember(points, maxGap) { ChartMath.segments(points, maxGap).flatMap { ChartMath.rangeRuns(it) } }
    val showDots = spanMs <= 3 * ChartViewport.HOUR_MS

    val currentViewport by rememberUpdatedState(viewport)
    val currentNow by rememberUpdatedState(nowMs)
    val change by rememberUpdatedState(onViewportChange)
    val reset by rememberUpdatedState(onReset)

    // No card of its own: it sits in the readings card with its buttons (GlucoseScreen).
    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset() }) }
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
                            when (mode) {
                                0 -> {
                                    drag += event.calculatePan()
                                    if (abs(drag.x) > slop && abs(drag.x) > abs(drag.y)) mode = 1
                                    else if (abs(drag.y) > slop) mode = -1
                                }
                                1 -> {
                                    val dx = event.calculatePan().x
                                    change(ChartViewport.transform(currentViewport, 1.0, 0.5, (-dx / plotW).toDouble(), currentNow))
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                2 -> {
                                    val zoom = event.calculateZoom().toDouble()
                                    val pan = event.calculatePan().x
                                    val focus = ((event.calculateCentroid(useCurrent = true).x - left) / plotW).coerceIn(0f, 1f)
                                    change(ChartViewport.transform(currentViewport, zoom, focus.toDouble(), (-pan / plotW).toDouble(), currentNow))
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
            val plotW = size.width - leftGutter
            val plotH = size.height - bottomGutter
            fun x(t: Long) = leftGutter + (t - startMs).toFloat() / spanMs * plotW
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
            for (t in ChartMath.timeTicksMinutes(startMs, endMs, ChartViewport.tickStepMinutes(spanMs))) {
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
                drawText(label, topLeft = Offset(lx, plotH + 3.dp.toPx()))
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
                // Zoomed in (≤ 3 h): every reading as a dot.
                if (showDots) for ((t, v) in points) {
                    drawCircle(lineColor(GlucoseRange.of(v)), radius = 3.dp.toPx(), center = Offset(x(t), y(v)))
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
                    val mids = ChartMath.midnights(startMs, endMs)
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
        }
    }
}
