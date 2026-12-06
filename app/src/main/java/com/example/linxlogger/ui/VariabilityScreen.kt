package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.CvBand
import com.example.linxlogger.stats.DayCv
import com.example.linxlogger.stats.PeriodResult
import com.example.linxlogger.stats.Variability
import com.example.linxlogger.stats.VariabilityData
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

fun cvColor(cv: Double): Color = when (CvBand.of(cv)) {
    CvBand.GOOD -> CvGood
    CvBand.BORDERLINE -> CvBorderline
    CvBand.HIGH -> CvHigh
}

internal fun Double.one() = String.format(Locale.US, "%.1f", this)

/**
 * Tab 2: glucose variability (CV = SD ÷ mean × 100, target < 36 %), layout from the dashboard
 * sketch (2026-12-06): period buttons, big CV with a traffic-light strip, SD and mean (+ GMI),
 * this week vs the week before, daily CV trend (30/60/90 d) and a short explanation.
 */
@Composable
fun VariabilityScreen(
    data: VariabilityData,
    periodDays: Int,
    onPeriod: (Int) -> Unit,
    trendDays: Int,
    onTrendDays: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val result = data.periods[periodDays]
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Period", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(Variability.PERIOD_DAYS, periodDays, { "$it d" }, onPeriod)
        }
        CvCard(result, data.computed)
        if (result?.stats != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            StatCard(
                "Standard deviation", result?.stats?.sdMmol, "spread around the mean",
                Modifier.weight(1f).fillMaxHeight()
            )
            val gmi = result?.stats?.takeIf { periodDays >= Variability.GMI_MIN_DAYS }
                ?.let { "GMI ≈ ${it.gmiPercent.one()} % · ${it.gmiMmolMol.roundToInt()} mmol/mol" }
                ?: "GMI from ${Variability.GMI_MIN_DAYS} days"
            StatCard("Mean glucose", result?.stats?.meanMmol, gmi, Modifier.weight(1f).fillMaxHeight())
        }
        if (data.thisWeek != null || data.lastWeek != null) WeekCard(data.thisWeek, data.lastWeek)
        TrendCard(data.trend.takeLast(trendDays), trendDays, onTrendDays)
        InfoCard()
    }
}

@Composable
private fun CvCard(result: PeriodResult?, computed: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Glucose CV · last ${result?.days ?: "…"} days",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.fillMaxWidth()
            )
            val cv = result?.stats?.cv
            if (cv == null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        !computed || result == null -> "…"
                        else -> collectingText(result.coverage, result.days)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(cv.one(), fontSize = 56.sp, fontWeight = FontWeight.Medium, color = cvColor(cv), lineHeight = 60.sp)
                    Text(" %", fontSize = 24.sp, color = cvColor(cv), modifier = Modifier.padding(bottom = 8.dp))
                }
                Text(
                    "target < ${Variability.TARGET.roundToInt()} %",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            CvStrip(cv)
        }
    }
}

/** A trend chart with fewer points than this is just a lone dot — show a message instead. */
internal const val MIN_TREND_POINTS = 3

/**
 * "Collecting data" text for a period below 70 % coverage, with the day it should be ready
 * if recording continues from now (exact while the period still reaches back before the first reading).
 */
internal fun collectingText(coverage: Double, days: Int, nowMs: Long = System.currentTimeMillis()): String {
    val missingMin = ((com.example.linxlogger.stats.Averages.MIN_COVERAGE - coverage) * days * 1440).coerceAtLeast(0.0)
    val ready = java.time.Instant.ofEpochMilli(nowMs + (missingMin * 60_000).toLong()).atZone(java.time.ZoneId.systemDefault())
    val date = ready.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    return "Collecting data — ${(coverage * 100).roundToInt()} % of the last $days days recorded, 70 % needed. Ready around $date."
}

/** 20–50 % strip: green < 36, yellow 36–40, red > 40, marker at the value. */
@Composable
private fun CvStrip(cv: Double?) =
    TrafficStrip(cv, 20.0, 50.0, Variability.TARGET, Variability.BORDER, listOf("20", "36", "40", "50 %"))

/**
 * Horizontal traffic-light strip from [lo] to [hi]: green below [good], yellow up to [border],
 * red above, a marker at [value]; [labels] for lo, good, border, hi.
 */
@Composable
internal fun TrafficStrip(value: Double?, lo: Double, hi: Double, good: Double, border: Double, labels: List<String>) {
    val marker = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
        fun x(v: Double) = ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.width
        val top = 9.dp.toPx(); val h = 6.dp.toPx()
        drawRect(CvGood, Offset(0f, top), Size(x(good), h))
        drawRect(CvBorderline, Offset(x(good), top), Size(x(border) - x(good), h))
        drawRect(CvHigh, Offset(x(border), top), Size(size.width - x(border), h))
        if (value != null) {
            val mx = x(value); val s = 5.dp.toPx()
            drawPath(Path().apply { moveTo(mx - s, 0f); lineTo(mx + s, 0f); lineTo(mx, top - 1f); close() }, marker)
        }
        for ((v, text) in listOf(lo, good, border, hi).zip(labels)) {
            val l = textMeasurer.measure(text, labelStyle)
            val lx = (x(v) - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
            drawText(l, topLeft = Offset(lx, top + h + 2.dp.toPx()))
        }
    }
}

@Composable
private fun StatCard(title: String, valueMmol: Double?, sub: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(valueMmol?.one() ?: "—", fontSize = 32.sp, fontWeight = FontWeight.Medium, lineHeight = 36.sp)
                if (valueMmol != null) Text(
                    " mmol/L", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WeekCard(thisWeek: Double?, lastWeek: Double?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("CV · this week vs the week before", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                WeekSide("Previous 7 days", lastWeek, Modifier.weight(1f))
                VerticalDivider()
                WeekSide("Last 7 days", thisWeek, Modifier.weight(1f))
            }
            if (thisWeek != null && lastWeek != null) {
                val delta = thisWeek - lastWeek
                val steadier = delta < 0
                Spacer(Modifier.height(6.dp))
                Text(
                    if (abs(delta) < 0.05) "same as the week before"
                    else "${if (steadier) "▼" else "▲"} ${abs(delta).one()} pts · ${if (steadier) "more stable" else "less stable"} than the week before",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (abs(delta) < 0.05) MaterialTheme.colorScheme.onSurfaceVariant else if (steadier) CvGood else CvHigh,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun WeekSide(label: String, cv: Double?, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (cv != null) Text("${cv.one()} %", fontSize = 28.sp, fontWeight = FontWeight.Medium, color = cvColor(cv))
        else Text("not enough data", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
    }
}

/** Daily CV as dots (traffic-light colours) + the rolling 7-day CV as a line; target lines at 36 / 40 %. */
@Composable
private fun TrendCard(days: List<DayCv>, trendDays: Int, onTrendDays: (Int) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CV trend", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                SegmentedChoice(Variability.TREND_CHOICES, trendDays, { "$it d" }, onTrendDays)
            }
            Spacer(Modifier.height(8.dp))
            val points = days.count { it.cv != null }
            if (points < MIN_TREND_POINTS) {
                Text(
                    "Collecting data — one point per full day, the chart starts at $MIN_TREND_POINTS days ($points so far).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                TrendChart(days)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).padding(0.dp)) { Canvas(Modifier.fillMaxSize()) { drawCircle(CvGood) } }
                    Text(" daily CV   ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val line = MaterialTheme.colorScheme.primary
                    Canvas(Modifier.size(14.dp, 2.dp)) { drawRect(line) }
                    Text(" 7-day rolling CV", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun TrendChart(days: List<DayCv>) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val line = MaterialTheme.colorScheme.primary
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    val values = days.flatMap { listOfNotNull(it.cv, it.rolling7) }
    val yLo = minOf(20.0, floor((values.minOrNull() ?: 20.0) / 5) * 5)
    val yHi = maxOf(50.0, ceil((values.maxOrNull() ?: 50.0) / 5) * 5)
    val labelEvery = when { days.size <= 30 -> 7; days.size <= 60 -> 14; else -> 21 }

    Canvas(Modifier.fillMaxWidth().height(190.dp)) {
        val left = 30.dp.toPx(); val bottom = 16.dp.toPx()
        val plotW = size.width - left; val plotH = size.height - bottom
        fun x(i: Int) = left + if (days.size <= 1) plotW / 2 else i * plotW / (days.size - 1)
        fun y(v: Double) = ((yHi - v) / (yHi - yLo)).toFloat() * plotH

        // Traffic-light background + target lines.
        drawRect(CvHigh.copy(alpha = 0.07f), Offset(left, 0f), Size(plotW, y(Variability.BORDER)))
        drawRect(CvBorderline.copy(alpha = 0.09f), Offset(left, y(Variability.BORDER)), Size(plotW, y(Variability.TARGET) - y(Variability.BORDER)))
        drawRect(CvGood.copy(alpha = 0.06f), Offset(left, y(Variability.TARGET)), Size(plotW, plotH - y(Variability.TARGET)))
        var v = yLo
        while (v <= yHi + 1e-9) {
            drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1f)
            val l = textMeasurer.measure("${v.roundToInt()}%", labelStyle)
            drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y(v) - l.size.height / 2f))
            v += 10.0
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
        drawLine(CvGood, Offset(left, y(Variability.TARGET)), Offset(size.width, y(Variability.TARGET)), 1.5f, pathEffect = dash)
        drawLine(CvHigh, Offset(left, y(Variability.BORDER)), Offset(size.width, y(Variability.BORDER)), 1.5f, pathEffect = dash)

        // Date labels, counted back from the newest day.
        for (i in days.indices) {
            if ((days.size - 1 - i) % labelEvery != 0) continue
            val l = textMeasurer.measure(days[i].date.format(fmt), labelStyle)
            val lx = (x(i) - l.size.width / 2f).coerceIn(left, size.width - l.size.width)
            drawText(l, topLeft = Offset(lx, plotH + 3.dp.toPx()))
        }

        // Rolling 7-day CV, broken where it is unknown.
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        var path: Path? = null
        days.forEachIndexed { i, d ->
            val r = d.rolling7
            if (r == null) { path?.let { drawPath(it, line, style = stroke) }; path = null; return@forEachIndexed }
            path = (path ?: Path().apply { moveTo(x(i), y(r)) }).apply { lineTo(x(i), y(r)) }
        }
        path?.let { drawPath(it, line, style = stroke) }

        // Daily CV dots.
        days.forEachIndexed { i, d -> d.cv?.let { drawCircle(cvColor(it), 3.dp.toPx(), Offset(x(i), y(it))) } }
    }
}

@Composable
private fun InfoCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Lower CV = more stable glucose, even with the same average.", style = MaterialTheme.typography.titleSmall)
            Text(
                "CV = standard deviation ÷ mean × 100. Target below 36 % (international consensus). " +
                    "Two people with the same 6.5 mmol/L average: SD 1.6 → CV 25 % (steady); SD 2.9 → CV 45 % " +
                    "(frequent swings, more risk of lows). Readings flagged by the sensor are left out; a period " +
                    "needs at least 70 % of its readings. GMI = estimated HbA1c from the average, not a lab value.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
