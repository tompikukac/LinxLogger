package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.example.linxlogger.stats.MonthGmi
import com.example.linxlogger.stats.PeriodResult
import com.example.linxlogger.stats.Variability
import com.example.linxlogger.stats.VariabilityData
import com.example.linxlogger.stats.gmiBand
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

fun gmiColor(gmi: Double): Color = when (gmiBand(gmi)) {
    CvBand.GOOD -> CvGood
    CvBand.BORDERLINE -> CvBorderline
    CvBand.HIGH -> CvHigh
}

private const val TARGET_DAYS = 90

/**
 * Tab 3: GMI (estimated HbA1c from the CGM average), layout from the dashboard sketch
 * (2026-12-06): period 14/30/90 d, big GMI with mmol/mol and a traffic-light strip
 * (green < 7 %, yellow 7–8 %, red > 8 %), data sufficiency, GMI per period, disclaimer,
 * 90-day average trend, monthly GMI history and a GMI → HbA1c table.
 */
@Composable
fun GmiScreen(data: VariabilityData, periodDays: Int, onPeriod: (Int) -> Unit, modifier: Modifier = Modifier) {
    val result = data.periods[periodDays]
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Period", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(Variability.GMI_PERIOD_DAYS, periodDays, { "$it d" }, onPeriod)
        }
        GmiCard(result, data.computed)
        Disclaimer()
        SufficiencyCard(data.coveredDays90, data.periods[TARGET_DAYS]?.coverage)
        // Only once one period has a value (three "not enough data" placeholders say nothing).
        if (data.periods.values.any { it.stats != null }) PeriodsCard(data.periods)
        AverageTrendCard(data.trend)
        MonthlyCard(data.months)
        TableCard(result?.stats?.gmiPercent)
    }
}

@Composable
private fun GmiCard(result: PeriodResult?, computed: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("GMI · last ${result?.days ?: "…"} days", style = MaterialTheme.typography.labelLarge, modifier = Modifier.fillMaxWidth())
            val s = result?.stats
            if (s == null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    if (!computed || result == null) "…"
                    else collectingText(result.coverage, result.days),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
            } else {
                val c = gmiColor(s.gmiPercent)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(s.gmiPercent.one(), fontSize = 56.sp, fontWeight = FontWeight.Medium, color = c, lineHeight = 60.sp)
                    Text(" %", fontSize = 24.sp, color = c, modifier = Modifier.padding(bottom = 8.dp))
                }
                Text("≈ ${s.gmiMmolMol.roundToInt()} mmol/mol", style = MaterialTheme.typography.titleMedium)
                Text(
                    "from a ${s.meanMmol.one()} mmol/L average · target < 7 %",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            TrafficStrip(s?.gmiPercent, 5.0, 10.0, Variability.GMI_TARGET, Variability.GMI_BORDER, listOf("5", "7", "8", "10 %"))
        }
    }
}

@Composable
private fun Disclaimer() {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("⚠", fontSize = 22.sp, color = CvBorderline)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("GMI is an estimate, not equivalent to lab HbA1c.", style = MaterialTheme.typography.titleSmall)
                Text(
                    "It is calculated only from the CGM average (GMI % = 3.31 + 0.02392 × average in mg/dL). " +
                        "A lab HbA1c can differ by 0.5 % or more (red-cell lifespan, anaemia, kidney disease). " +
                        "Needs at least 14 days; 90 days matches what HbA1c reflects. Discuss changes with your care team.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Ring "N of 90 days" + the 14 / 30 / 90-day steps. */
@Composable
private fun SufficiencyCard(coveredDays: Int, coverage90: Double?) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val ringColor = when {
        coveredDays >= 30 -> CvGood
        coveredDays >= Variability.GMI_MIN_DAYS -> CvBorderline
        else -> CvHigh
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Data sufficiency", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = 9.dp.toPx()
                        val inset = w / 2
                        val arcSize = Size(size.width - w, size.height - w)
                        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
                        drawArc(
                            ringColor, -90f, 360f * (coveredDays.toFloat() / TARGET_DAYS).coerceIn(0f, 1f), false,
                            Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round)
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$coveredDays", fontSize = 22.sp, fontWeight = FontWeight.Medium, lineHeight = 24.sp)
                        Text(if (coveredDays == 1) "full day" else "full days", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 12.sp)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Step("Minimum", 14, coveredDays)
                    Step("Reliable", 30, coveredDays)
                    Step("Optimal", 90, coveredDays)
                    Text(
                        "Full day = a completed day with at least 70 % of its readings" +
                            (coverage90?.let { " · ${(it * 100).roundToInt()} % of the last 90 days recorded" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun Step(label: String, days: Int, have: Int) {
    val ok = have >= days
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("$label ($days days)", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(if (ok) "✓" else "${days - have} to go", style = MaterialTheme.typography.bodySmall,
            color = if (ok) CvGood else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PeriodsCard(periods: Map<Int, PeriodResult>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("GMI by period", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                for (d in Variability.GMI_PERIOD_DAYS) {
                    val s = periods[d]?.stats
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$d days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s != null) {
                            Text("${s.gmiPercent.one()} %", fontSize = 22.sp, fontWeight = FontWeight.Medium, color = gmiColor(s.gmiPercent))
                            Text("avg ${s.meanMmol.one()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("—", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("not enough data", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Daily averages (dots) + 14-day average (line), with the averages that give GMI 7 % and 8 %. */
@Composable
private fun AverageTrendCard(days: List<DayCv>) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val line = MaterialTheme.colorScheme.primary
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
            Text("Average glucose · last 90 days", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            val points = days.count { it.meanMmol != null }
            if (points < MIN_TREND_POINTS) {
                Text("Collecting data — one point per full day, the chart starts at $MIN_TREND_POINTS days ($points so far).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val values = days.flatMap { listOfNotNull(it.meanMmol, it.rolling14Mmol) }
            val g7 = Variability.meanForGmi(7.0); val g8 = Variability.meanForGmi(8.0)
            val yLo = minOf(4.0, floor(values.min()))
            val yHi = maxOf(12.0, ceil(values.max()))
            Canvas(Modifier.fillMaxWidth().height(190.dp)) {
                val left = 26.dp.toPx(); val bottom = 16.dp.toPx()
                val plotW = size.width - left; val plotH = size.height - bottom
                fun x(i: Int) = left + if (days.size <= 1) plotW / 2 else i * plotW / (days.size - 1)
                fun y(v: Double) = ((yHi - v) / (yHi - yLo)).toFloat() * plotH
                var v = ceil(yLo / 2) * 2
                while (v <= yHi + 1e-9) {
                    drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1f)
                    val l = textMeasurer.measure("${v.roundToInt()}", labelStyle)
                    drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y(v) - l.size.height / 2f))
                    v += 2.0
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                for ((mv, c, t) in listOf(Triple(g7, CvGood, "GMI 7 %"), Triple(g8, CvHigh, "GMI 8 %"))) {
                    drawLine(c, Offset(left, y(mv)), Offset(size.width, y(mv)), 1.5f, pathEffect = dash)
                    val l = textMeasurer.measure("$t = ${mv.one()}", labelStyle.copy(color = c))
                    drawText(l, topLeft = Offset(size.width - l.size.width, y(mv) - l.size.height - 1.dp.toPx()))
                }
                for (i in days.indices) {
                    if ((days.size - 1 - i) % 21 != 0) continue
                    val l = textMeasurer.measure(days[i].date.format(fmt), labelStyle)
                    drawText(l, topLeft = Offset((x(i) - l.size.width / 2f).coerceIn(left, size.width - l.size.width), plotH + 3.dp.toPx()))
                }
                days.forEachIndexed { i, d -> d.meanMmol?.let { drawCircle(line.copy(alpha = 0.45f), 2.5.dp.toPx(), Offset(x(i), y(it))) } }
                val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                var path: Path? = null
                days.forEachIndexed { i, d ->
                    val r = d.rolling14Mmol
                    if (r == null) { path?.let { drawPath(it, line, style = stroke) }; path = null; return@forEachIndexed }
                    path = (path ?: Path().apply { moveTo(x(i), y(r)) }).apply { lineTo(x(i), y(r)) }
                }
                path?.let { drawPath(it, line, style = stroke) }
            }
            Text("dots = daily average · line = 14-day average · mmol/L", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Monthly GMI bars (last 12 months); the running month faded. */
@Composable
private fun MonthlyCard(months: List<MonthGmi>) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val valueStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
            Text("GMI history · monthly", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            val values = months.mapNotNull { it.gmi }
            if (values.isEmpty()) {
                Text(
                    "Collecting data — a month gets a bar once it has ${Variability.MONTH_MIN_DAYS} full days.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }
            val yLo = 5.0
            val yHi = maxOf(10.0, ceil(values.maxOrNull() ?: 10.0))
            Canvas(Modifier.fillMaxWidth().height(170.dp)) {
                val left = 26.dp.toPx(); val bottom = 16.dp.toPx()
                val plotW = size.width - left; val plotH = size.height - bottom
                fun y(v: Double) = ((yHi - v.coerceAtLeast(yLo)) / (yHi - yLo)).toFloat() * plotH
                var v = yLo
                while (v <= yHi + 1e-9) {
                    drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), strokeWidth = 1f)
                    val l = textMeasurer.measure("${v.roundToInt()}%", labelStyle)
                    drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y(v) - l.size.height / 2f))
                    v += 1.0
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                drawLine(CvGood, Offset(left, y(7.0)), Offset(size.width, y(7.0)), 1.5f, pathEffect = dash)
                drawLine(CvHigh, Offset(left, y(8.0)), Offset(size.width, y(8.0)), 1.5f, pathEffect = dash)
                val slot = plotW / months.size
                months.forEachIndexed { i, m ->
                    val cx = left + slot * (i + 0.5f)
                    val bw = slot * 0.62f
                    m.gmi?.let { g ->
                        drawRect(gmiColor(g).copy(alpha = if (m.current) 0.35f else 0.85f), Offset(cx - bw / 2, y(g)), Size(bw, plotH - y(g)))
                        val l = textMeasurer.measure(g.one() + if (m.current) "*" else "", valueStyle)
                        drawText(l, topLeft = Offset(cx - l.size.width / 2f, y(g) - l.size.height))
                    }
                    val name = m.month.month.getDisplayName(JTextStyle.SHORT, Locale.getDefault()).take(3)
                    val l = textMeasurer.measure(name, labelStyle)
                    drawText(l, topLeft = Offset(cx - l.size.width / 2f, plotH + 3.dp.toPx()))
                }
            }
            Text(
                "A month needs at least ${Variability.MONTH_MIN_DAYS} full days · * this month so far (faded)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/** GMI % → mmol/mol, and the average that gives it; the row nearest the current GMI highlighted. */
@Composable
private fun TableCard(current: Double?) {
    val rows = listOf(5.5, 6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0, 10.0)
    val nearest = current?.let { c -> rows.minBy { kotlin.math.abs(it - c) } }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("GMI → estimated HbA1c", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            @Composable
            fun RowOf(a: String, b: String, c: String, color: Color, mark: Color?, highlight: Boolean) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (highlight) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(14.dp)) { if (mark != null) Box(Modifier.size(8.dp).background(mark, RoundedCornerShape(2.dp))) }
                    Text(a, Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, color = color)
                    Text(b, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = color, textAlign = TextAlign.End)
                    Text(c, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = color, textAlign = TextAlign.End)
                }
            }
            RowOf("GMI %", "HbA1c\nmmol/mol", "Average\nmmol/L", muted, null, false)
            HorizontalDivider()
            for (g in rows) {
                val mean = Variability.meanForGmi(g)
                RowOf(
                    g.one() + if (g == nearest) "  ◀ you" else "",
                    "${Variability.percentToMmolMol(g).roundToInt()}",
                    mean.one(),
                    MaterialTheme.colorScheme.onSurface, gmiColor(g), g == nearest,
                )
            }
        }
    }
}
