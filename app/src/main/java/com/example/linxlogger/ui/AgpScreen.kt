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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.Agp
import com.example.linxlogger.stats.AgpResult
import com.example.linxlogger.stats.AgpSlot
import com.example.linxlogger.stats.TirBand
import com.example.linxlogger.ui.theme.AgpBand
import com.example.linxlogger.ui.theme.AgpMedian
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import com.example.linxlogger.ui.theme.MealZone
import com.example.linxlogger.ui.theme.NightZone
import com.example.linxlogger.ui.theme.TirHigh
import com.example.linxlogger.ui.theme.TirInRange
import com.example.linxlogger.ui.theme.TirLow
import com.example.linxlogger.ui.theme.TirVeryHigh
import com.example.linxlogger.ui.theme.TirVeryLow
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

fun tirColor(b: TirBand): Color = when (b) {
    TirBand.VERY_HIGH -> TirVeryHigh
    TirBand.HIGH -> TirHigh
    TirBand.IN_RANGE -> TirInRange
    TirBand.LOW -> TirLow
    TirBand.VERY_LOW -> TirVeryLow
}

/** Consensus goals: (text, met?) per band; bands without their own goal → null. */
private fun goal(b: TirBand, share: Double): Pair<String, Boolean>? = when (b) {
    TirBand.VERY_HIGH -> "< 5 %" to (share < 0.05)
    TirBand.IN_RANGE -> "> 70 %" to (share > 0.70)
    TirBand.VERY_LOW -> "< 1 %" to (share < 0.01)
    else -> null
}

/**
 * Tab 4: Ambulatory Glucose Profile (2026-12-06, from the AGP dashboard sketch): period
 * 14/30/90 d, summary (days, average, GMI, CV), the AGP itself (median, 25–75 % and 5–95 %
 * bands over 24 h, 3.0 / 3.9 / 10.0 lines, night and meal zones), the five consensus
 * time-in-range bands as a donut + table, and an explanation.
 */
@Composable
fun AgpScreen(data: Map<Int, AgpResult>?, periodDays: Int, onPeriod: (Int) -> Unit, modifier: Modifier = Modifier) {
    val r = data?.get(periodDays)
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AGP period", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(Agp.PERIOD_DAYS, periodDays, { "$it d" }, onPeriod)
        }
        when {
            data == null -> Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            r == null || r.meanMmol == null -> Card(Modifier.fillMaxWidth()) {
                Text("No readings in this period yet.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                SummaryCard(r)
                ProfileCard(r)
                TirCard(r)
            }
        }
        NoteCard()
    }
}

@Composable
private fun SummaryCard(r: AgpResult) {
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp, horizontal = 8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Kv(if (r.coveredDays == 1) "Full day" else "Full days", "${r.coveredDays}", "of ${r.days}", Modifier.weight(1f))
                Kv("Average", r.meanMmol?.one() ?: "—", "mmol/L", Modifier.weight(1f))
                Kv("GMI", r.gmi?.let { "${it.one()} %" } ?: "—", "estimate", Modifier.weight(1f), r.gmi?.let { gmiColor(it) })
                Kv("CV", r.cv?.let { "${it.one()} %" } ?: "—", "target < 36 %", Modifier.weight(1f), r.cv?.let { cvColor(it) })
            }
            if (r.firstDate != null && r.lastDate != null) Text(
                "${r.firstDate.format(fmt)} – ${r.lastDate.format(fmt)} · full day = a completed day with at least 70\u00A0% of its readings",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Kv(label: String, value: String, sub: String, modifier: Modifier, color: Color? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Medium, color = color ?: MaterialTheme.colorScheme.onSurface)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProfileCard(r: AgpResult) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
            Text("Ambulatory Glucose Profile", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
            if (!r.reliable) Text(
                "Preliminary — ${r.coveredDays} of the ${Agp.MIN_DAYS} full days the standard needs.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp)
            )
            Spacer(Modifier.height(8.dp))
            ProfileChart(r.slots)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(AgpMedian, 3.dp); Legend("median   ")
                Swatch(AgpBand.copy(alpha = 0.6f), 9.dp); Legend("25–75 %   ")
                Swatch(AgpBand.copy(alpha = 0.22f), 9.dp); Legend("5–95 %")
            }
            Row(Modifier.padding(start = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(MealZone.copy(alpha = 0.4f), 9.dp); Legend("meal times   ")
                Swatch(NightZone.copy(alpha = 0.4f), 9.dp); Legend("night 23–06 · mmol/L")
            }
        }
    }
}

@Composable private fun Swatch(c: Color, h: androidx.compose.ui.unit.Dp) =
    Box(Modifier.size(14.dp, h).background(c, RoundedCornerShape(2.dp)))

@Composable private fun Legend(t: String) =
    Text(" $t", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ProfileChart(slots: List<AgpSlot?>) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val yLo = 0.0; val yHi = 22.0
    Canvas(Modifier.fillMaxWidth().height(280.dp)) {
        val left = 24.dp.toPx(); val bottom = 16.dp.toPx(); val top = 14.dp.toPx()
        val plotW = size.width - left; val plotH = size.height - bottom - top
        fun x(hour: Double) = left + (hour / 24.0).toFloat() * plotW
        fun y(v: Double) = top + ((yHi - v) / (yHi - yLo)).toFloat() * plotH
        fun zone(a: Double, b: Double, c: Color, alpha: Float, label: String?) {
            drawRect(c.copy(alpha = alpha), Offset(x(a), top), Size(x(b) - x(a), plotH))
            if (label != null) {
                val l = textMeasurer.measure(label, labelStyle.copy(color = c, fontSize = 9.sp))
                drawText(l, topLeft = Offset((x(a) + x(b)) / 2 - l.size.width / 2f, 0f))
            }
        }
        // Night 23–06 and meal zones.
        zone(0.0, 6.0, NightZone, 0.07f, "Night")
        zone(23.0, 24.0, NightZone, 0.07f, null)
        zone(7.0, 9.0, MealZone, 0.07f, "Breakfast")
        zone(12.0, 14.0, MealZone, 0.07f, "Lunch")
        zone(18.0, 20.0, MealZone, 0.07f, "Dinner")
        // Target 3.9–10.0 shaded.
        drawRect(TirInRange.copy(alpha = 0.06f), Offset(left, y(10.0)), Size(plotW, y(3.9) - y(10.0)))
        for (v in listOf(0.0, 4.0, 8.0, 12.0, 16.0, 20.0)) {
            drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), 1f)
            val l = textMeasurer.measure("${v.roundToInt()}", labelStyle)
            drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y(v) - l.size.height / 2f))
        }
        for (h in 0..24 step 3) {
            drawLine(grid, Offset(x(h.toDouble()), top), Offset(x(h.toDouble()), top + plotH), 1f)
            val l = textMeasurer.measure("%02d".format(h), labelStyle)
            drawText(l, topLeft = Offset((x(h.toDouble()) - l.size.width / 2f).coerceIn(left, size.width - l.size.width), top + plotH + 2.dp.toPx()))
        }
        // Bands and median, broken where a slot has too few readings. Slot i sits at its middle.
        fun slotX(i: Int) = x((i + 0.5) * Agp.SLOT_MIN / 60.0)
        fun runs(): List<IntRange> {
            val out = mutableListOf<IntRange>(); var start = -1
            for (i in 0..slots.size) {
                val ok = i < slots.size && slots[i] != null
                if (ok && start < 0) start = i
                if (!ok && start >= 0) { out += start until i; start = -1 }
            }
            return out
        }
        fun DrawScope.band(run: IntRange, lo: (AgpSlot) -> Double, hi: (AgpSlot) -> Double, alpha: Float) {
            val p = Path()
            run.forEachIndexed { k, i -> val s = slots[i]!!; if (k == 0) p.moveTo(slotX(i), y(hi(s))) else p.lineTo(slotX(i), y(hi(s))) }
            run.reversed().forEach { i -> p.lineTo(slotX(i), y(lo(slots[i]!!))) }
            p.close()
            drawPath(p, AgpBand.copy(alpha = alpha))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        for (run in runs()) {
            band(run, { it.p5 }, { it.p95 }, 0.22f)
            band(run, { it.p25 }, { it.p75 }, 0.6f)
            for (edge in listOf<(AgpSlot) -> Double>({ it.p5 }, { it.p95 })) {
                val p = Path(); run.forEachIndexed { k, i -> val v = y(edge(slots[i]!!)); if (k == 0) p.moveTo(slotX(i), v) else p.lineTo(slotX(i), v) }
                drawPath(p, AgpBand, style = Stroke(1.dp.toPx(), pathEffect = dash))
            }
            val m = Path(); run.forEachIndexed { k, i -> val v = y(slots[i]!!.p50); if (k == 0) m.moveTo(slotX(i), v) else m.lineTo(slotX(i), v) }
            drawPath(m, AgpMedian, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Thresholds.
        val thresholdDash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))
        for ((v, c, label, dashed) in listOf(
            Quad(10.0, TirHigh, "High 10.0", false), Quad(3.9, TirLow, "Low 3.9", false), Quad(3.0, TirVeryLow, "Very low 3.0", true),
        )) {
            drawLine(c, Offset(left, y(v)), Offset(size.width, y(v)), 1.5.dp.toPx(), pathEffect = if (dashed) thresholdDash else null)
            val l = textMeasurer.measure(label, labelStyle.copy(color = c, fontSize = 9.sp))
            val ly = if (v < 4.5) y(v) + 1.dp.toPx() else y(v) - l.size.height - 1.dp.toPx()
            drawText(l, topLeft = Offset(size.width - l.size.width - 2.dp.toPx(), if (v == 3.0) ly + 2.dp.toPx() else if (v == 3.9) y(v) - l.size.height - 1.dp.toPx() else ly))
        }
    }
}

private data class Quad(val v: Double, val c: Color, val label: String, val dashed: Boolean)

@Composable
private fun TirCard(r: AgpResult) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Time in ranges · last ${r.days} days", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = 18.dp.toPx()
                        val inset = w / 2
                        val arc = Size(size.width - w, size.height - w)
                        drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(w))
                        var start = -90f
                        for (b in TirBand.entries) {
                            val sweep = (r.bands[b] ?: 0.0).toFloat() * 360f
                            if (sweep > 0f) drawArc(tirColor(b), start, sweep, false, Offset(inset, inset), arc, style = Stroke(w))
                            start += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${((r.bands[TirBand.IN_RANGE] ?: 0.0) * 100).roundToInt()} %", fontSize = 22.sp,
                            fontWeight = FontWeight.Medium, color = TirInRange, lineHeight = 24.sp)
                        Text("in range", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 12.sp)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (b in TirBand.entries) {
                        val share = r.bands[b] ?: 0.0
                        val mins = (share * 1440).roundToInt()
                        val g = goal(b, share)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(tirColor(b), RoundedCornerShape(2.dp)))
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                                Text(b.label, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${b.range} · ${if (mins >= 60) "${mins / 60}\u00A0h\u00A0${mins % 60}\u00A0min" else "$mins\u00A0min"}/day",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(String.format(Locale.US, "%.1f %%", share * 100), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                if (g != null) Text(
                                    "goal ${g.first} ${if (g.second) "✓" else "✕"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (g.second) CvGood else CvHigh
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Each day's readings are overlaid — shows patterns across time of day.", style = MaterialTheme.typography.titleSmall)
            Text(
                "Narrow bands = the same pattern every day; wide bands = days differ (look where they widen). " +
                    "A median above 10.0 after meals or below 3.9 at night is the usual thing to discuss. " +
                    "The standard needs at least ${Agp.MIN_DAYS} days with 70 % of readings. The phone keeps every reading " +
                    "for 14 days (longer only until uploaded), so 30 and 90 days show what is stored. Readings flagged by the sensor are left out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
