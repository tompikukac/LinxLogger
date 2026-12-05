package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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

/** Window shown by the chart — the same 24 h as the list. */
private const val CHART_WINDOW_MS = 24 * 3_600_000L

private fun lineColor(range: GlucoseRange) = when (range) {
    GlucoseRange.VERY_LOW -> LineVeryLow
    GlucoseRange.LOW -> LineLow
    GlucoseRange.IN_RANGE -> LineInRange
    GlucoseRange.UPPER -> LineUpper
    GlucoseRange.HIGH -> LineHigh
    GlucoseRange.VERY_HIGH -> LineVeryHigh
}

/** Glucose line chart (mmol/L) of the last 24 h, target range shaded, line coloured by range. */
@Composable
fun GlucoseChart(readings: List<GlucoseReading>, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val bandColor = TargetBand.copy(alpha = 0.14f)
    val upperBandColor = TargetBand.copy(alpha = 0.07f)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    // Recomputed whenever a new reading arrives (once a minute).
    val endMs = remember(readings) { maxOf(System.currentTimeMillis(), readings.lastOrNull()?.epochMillis ?: 0L) }
    val startMs = endMs - CHART_WINDOW_MS
    val points = remember(readings, startMs) {
        readings.filter { it.epochMillis >= startMs }.map { it.epochMillis to it.mmol }
    }
    val (yLo, yHi) = remember(points) { ChartMath.yRange(points.map { it.second }) }
    val runs = remember(points) { ChartMath.segments(points).flatMap { ChartMath.rangeRuns(it) } }

    Card(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            val leftGutter = 28.dp.toPx()
            val bottomGutter = 18.dp.toPx()
            val plotW = size.width - leftGutter
            val plotH = size.height - bottomGutter
            fun x(t: Long) = leftGutter + (t - startMs).toFloat() / CHART_WINDOW_MS * plotW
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

            // Vertical grid + time labels every 3 h; a label that would be cut off at
            // the edges or overlap its neighbour is left out (its grid line stays).
            var lastLabelRight = Float.NEGATIVE_INFINITY
            for (t in ChartMath.timeTicks(startMs, endMs, stepHours = 3)) {
                val xx = x(t)
                drawLine(gridColor, Offset(xx, 0f), Offset(xx, plotH), strokeWidth = 1f)
                val label = textMeasurer.measure(timeFmt.format(Date(t)), labelStyle)
                val lx = xx - label.size.width / 2f
                val fits = lx >= leftGutter - 4.dp.toPx() && lx + label.size.width <= size.width &&
                    lx >= lastLabelRight + 4.dp.toPx()
                if (!fits) continue
                drawText(label, topLeft = Offset(lx, plotH + 3.dp.toPx()))
                lastLabelRight = lx + label.size.width
            }

            // Glucose line, broken at gaps, coloured by range (colour changes exactly at the boundary).
            val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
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

            // Latest reading highlighted in its range colour.
            points.lastOrNull()?.let { (t, v) ->
                drawCircle(lineColor(GlucoseRange.of(v)), radius = 5.dp.toPx(), center = Offset(x(t), y(v)))
            }
        }
    }
}
