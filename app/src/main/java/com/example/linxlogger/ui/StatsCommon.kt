package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.CvBand
import com.example.linxlogger.stats.TirBand
import com.example.linxlogger.stats.TirRange
import com.example.linxlogger.ui.theme.RangeHigh
import com.example.linxlogger.ui.theme.RangeInRange
import com.example.linxlogger.ui.theme.RangeLow
import com.example.linxlogger.ui.theme.RangeUpper
import com.example.linxlogger.ui.theme.RangeVeryHigh
import com.example.linxlogger.stats.gmiBand
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import com.example.linxlogger.ui.theme.TirHigh
import com.example.linxlogger.ui.theme.TirInRange
import com.example.linxlogger.ui.theme.TirLow
import com.example.linxlogger.ui.theme.TirVeryHigh
import com.example.linxlogger.ui.theme.TirVeryLow
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.Locale
import kotlin.math.roundToInt

// Helpers shared by the Stats pages and the Glucose tab: colours per band, consensus goals, number formats, the 'collecting data' text, the traffic-light strip (M15 item 17).

fun tirColor(b: TirBand): Color = when (b) {
    TirBand.VERY_HIGH -> TirVeryHigh
    TirBand.HIGH -> TirHigh
    TirBand.IN_RANGE -> TirInRange
    TirBand.LOW -> TirLow
    TirBand.VERY_LOW -> TirVeryLow
}

/** Stats › TIR colours = the glucose card's range colours, as on the Grafana dashboard. */
fun rangeColor(b: TirRange): Color = when (b) {
    TirRange.VERY_HIGH -> RangeVeryHigh
    TirRange.HIGH -> RangeHigh
    TirRange.MID_HIGH -> RangeUpper
    TirRange.IN_RANGE -> RangeInRange
    TirRange.LOW -> RangeLow
}

/** Goals of the Stats › TIR bands (consensus: very high < 5 %, below 3.9 < 4 %); others → null. */
internal fun goal(b: TirRange, share: Double): Pair<String, Boolean>? = when (b) {
    TirRange.VERY_HIGH -> "< 5 %" to (share < 0.05)
    TirRange.LOW -> "< 4 %" to (share < 0.04)
    else -> null
}

/**
 * Time per day for a band share ("23 h 32 min/day", "28 min/day"), kept on one line: no-break
 * spaces and word joiners around the slash, so large fonts wrap before it, never inside.
 */
internal fun perDayText(share: Double): String {
    val mins = (share * 1440).roundToInt()
    val t = if (mins >= 60) "${mins / 60}\u00A0h\u00A0${mins % 60}\u00A0min" else "$mins\u00A0min"
    return "$t\u2060/\u2060day"
}

/** Consensus goals: (text, met?) per band; bands without their own goal → null. */
internal fun goal(b: TirBand, share: Double): Pair<String, Boolean>? = when (b) {
    TirBand.VERY_HIGH -> "< 5 %" to (share < 0.05)
    TirBand.IN_RANGE -> "> 70 %" to (share > 0.70)
    TirBand.VERY_LOW -> "< 1 %" to (share < 0.01)
    else -> null
}

fun cvColor(cv: Double): Color = when (CvBand.of(cv)) {
    CvBand.GOOD -> CvGood
    CvBand.BORDERLINE -> CvBorderline
    CvBand.HIGH -> CvHigh
}

internal fun Double.one() = String.format(Locale.US, "%.1f", this)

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

fun gmiColor(gmi: Double): Color = when (gmiBand(gmi)) {
    CvBand.GOOD -> CvGood
    CvBand.BORDERLINE -> CvBorderline
    CvBand.HIGH -> CvHigh
}

internal fun Double.mmolText() = String.format(Locale.US, "%.1f", this)
