package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.data.Retention
import com.example.linxlogger.stats.Averages
import com.example.linxlogger.stats.DailyTir
import com.example.linxlogger.stats.DayTir
import com.example.linxlogger.stats.TirBand
import com.example.linxlogger.stats.TirPeriod
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import com.example.linxlogger.ui.theme.TirInRange
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Stats › TIR (M15 item 16, 2026-12-06): time in the five consensus ranges for 7/14/30/90 days
 * (stacked bar + table with goals) and one stacked bar per day. From the raw readings, which the
 * phone keeps for 90 days; older hours keep their per-band counts for longer periods later.
 */
@Composable
fun TirScreen(data: Map<Int, TirPeriod>?, periodDays: Int, onPeriod: (Int) -> Unit, modifier: Modifier = Modifier) {
    val r = data?.get(periodDays)
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Period", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SegmentedChoice(DailyTir.PERIOD_DAYS, periodDays, { "$it d" }, onPeriod)
        }
        when {
            data == null -> Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            r == null || r.counts.total == 0 -> Card(Modifier.fillMaxWidth()) {
                Text("No readings in this period yet.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                SummaryCard(r)
                PerDayCard(r)
            }
        }
        NoteCard()
    }
}

private fun pct(share: Double) = String.format(Locale.US, "%.1f %%", share * 100)

private fun perDay(share: Double): String {
    val mins = (share * 1440).roundToInt()
    return if (mins >= 60) "${mins / 60} h ${mins % 60} min/day" else "$mins min/day"
}

@Composable
private fun SummaryCard(r: TirPeriod) {
    val inRange = r.share(TirBand.IN_RANGE)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Time in ranges · last ${r.days} days", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${(inRange * 100).roundToInt()} %", fontSize = 34.sp, fontWeight = FontWeight.Medium,
                    color = TirInRange, lineHeight = 36.sp)
                Text(" in range (3.9–10.0)", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 4.dp, bottom = 5.dp))
            }
            Text(
                if (r.coverage >= Averages.MIN_COVERAGE) "${(r.coverage * 100).roundToInt()} % of the period recorded"
                else collectingText(r.coverage, r.days),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            // Stacked bar: very low on the left … very high on the right.
            Row(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                for (b in TirBand.entries.reversed()) {
                    val s = r.share(b)
                    if (s > 0) Box(Modifier.weight(s.toFloat()).fillMaxHeight().background(tirColor(b)))
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (b in TirBand.entries) {
                    val share = r.share(b)
                    val g = goal(b, share)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(tirColor(b), RoundedCornerShape(2.dp)))
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(b.label, style = MaterialTheme.typography.bodyMedium)
                            Text("${b.range} · ${perDay(share)}", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(pct(share), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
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

/** A day with too few readings (or today, still running) is drawn faded. */
private fun DayTir.complete() = !today && coverage >= Averages.MIN_COVERAGE

@Composable
private fun PerDayCard(r: TirPeriod) {
    val measurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val days = r.perDay
    val labelEvery = ceil(days.size / 7.0).toInt().coerceAtLeast(1)
    val fmt = DateTimeFormatter.ofPattern(if (days.size <= 7) "EEE" else "d MMM", Locale.getDefault())
    val showNumbers = days.size <= 14
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Per day", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Canvas(Modifier.fillMaxWidth().height(if (showNumbers) 190.dp else 170.dp)) {
                val labelH = 16.dp.toPx()
                val numH = if (showNumbers) 16.dp.toPx() else 0f
                val top = numH
                val h = size.height - labelH - top
                val slot = size.width / days.size
                val gap = (slot * 0.25f).coerceIn(1f, 6.dp.toPx())
                val w = slot - gap
                val radius = CornerRadius((w / 6).coerceAtMost(3.dp.toPx()))
                val numStyle = TextStyle(fontSize = 9.sp, color = labelColor)
                // Baseline, so days without readings still show where they are.
                drawLine(labelColor.copy(alpha = 0.35f), Offset(0f, top + h), Offset(size.width, top + h), 1.dp.toPx())
                days.forEachIndexed { i, d ->
                    val x = i * slot + gap / 2
                    drawRoundRect(track, Offset(x, top), Size(w, h), radius)
                    if (d.counts.total == 0) return@forEachIndexed
                    val alpha = if (d.complete()) 1f else 0.4f
                    // From the bottom: very low, low, in range, high, very high.
                    var y = top + h
                    for (b in TirBand.entries.reversed()) {
                        val bh = (d.share(b) * h).toFloat()
                        if (bh <= 0f) continue
                        drawRect(tirColor(b).copy(alpha = alpha), Offset(x, y - bh), Size(w, bh))
                        y -= bh
                    }
                    if (showNumbers) {
                        val t = measurer.measure("${(d.share(TirBand.IN_RANGE) * 100).roundToInt()}", numStyle)
                        drawText(t, topLeft = Offset(x + (w - t.size.width) / 2, top - t.size.height - 2.dp.toPx()))
                    }
                }
                // Date labels, counted back from today so the newest day always has one.
                val labelStyle = TextStyle(fontSize = 10.sp, color = labelColor)
                for (i in days.indices.reversed() step labelEvery) {
                    val t = measurer.measure(days[i].date.format(fmt), labelStyle)
                    val cx = i * slot + slot / 2
                    val lx = (cx - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
                    drawText(t, topLeft = Offset(lx, size.height - t.size.height))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                (if (showNumbers) "Numbers = % in range that day. " else "") +
                    "Faded = today or a day with less than 70 % of readings.",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
            )
        }
    }
}

@Composable
private fun NoteCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Time in range is the share of readings in each range.", style = MaterialTheme.typography.titleSmall)
            Text(
                "Consensus goals for most adults with diabetes: in range (3.9–10.0) more than 70 %, " +
                    "below 3.9 less than 4 %, below 3.0 less than 1 %, above 10.0 less than 25 %, above 13.9 less than 5 %. " +
                    "The period is the last N calendar days including today. The phone keeps every reading for " +
                    "${Retention.RAW_KEEP_DAYS} days; older hours keep their minutes per range. Readings flagged by the sensor are left out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
