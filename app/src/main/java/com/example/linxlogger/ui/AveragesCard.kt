package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.AverageStat
import com.example.linxlogger.stats.Averages
import com.example.linxlogger.stats.GlucoseAverages
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.drawscope.Stroke
import com.example.linxlogger.stats.CvBand
import com.example.linxlogger.stats.sdBand
import com.example.linxlogger.ui.theme.CvBorderline
import com.example.linxlogger.ui.theme.CvGood
import com.example.linxlogger.ui.theme.CvHigh
import com.example.linxlogger.ui.theme.Mauve
import com.example.linxlogger.ui.theme.OnRange
import com.example.linxlogger.ui.theme.RangeInRange
import com.example.linxlogger.ui.theme.RangeUpper
import kotlin.math.roundToInt

/**
 * 24 h average and overnight (03–07) average, each on a small 3–10 mmol/L scale with the
 * range typical without diabetes shaded green over the target with diabetes in yellow, and a
 * marker at the value (layout "D", 2026-12-05; colour-coded 2026-12-06). The 24 h bar also shows
 * average ± SD as a bracket, with SD and CV chips underneath (option B2, 2026-12-07).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AveragesCard(averages: GlucoseAverages) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AverageBar("Average · last 24 h", averages.day, Averages.DAY_TYPICAL, Averages.DAY_DIABETES_TARGET, showSpread = true)
            averages.day?.let { SpreadRow(it) }
            AverageBar("Overnight · 03–07", averages.night, Averages.NIGHT_TYPICAL, Averages.NIGHT_DIABETES_TARGET)
            // Legend: the two entries wrap as wholes with large fonts (FlowRow), never mid-entry.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((colour, text) in listOf(GREEN_BAND to "typical without\u00A0diabetes", YELLOW_BAND to "target with\u00A0diabetes")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LegendDot(colour)
                        Text(" $text", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}

private val GREEN_BAND = RangeInRange.copy(alpha = 0.75f)
private val YELLOW_BAND = RangeUpper.copy(alpha = 0.55f)

@Composable
private fun LegendDot(color: Color) =
    Box(Modifier.size(8.dp).background(color, RoundedCornerShape(2.dp)))

@Composable
private fun AverageBar(
    label: String,
    stat: AverageStat?,
    typical: ClosedFloatingPointRange<Double>,
    diabetes: ClosedFloatingPointRange<Double>,
    showSpread: Boolean = false,
) {
    val value = stat?.mmol
    val sd = if (showSpread) stat?.sdMmol else null
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val marker = MaterialTheme.colorScheme.onSurface
    val scaleColor = MaterialTheme.colorScheme.outline
    val measurer = rememberTextMeasurer()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                label, Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (value != null) {
                Text(value.mmolText(), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(" mmol/L", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    if (stat == null) "…" else "not enough data yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        // Bar (16 dp) + scale numbers 3 … 10 underneath (M15 item 11, 2026-12-06).
        Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val barArea = 16.dp.toPx()
            val barH = 10.dp.toPx()
            val top = (barArea - barH) / 2
            val r = CornerRadius(barH / 2, barH / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, barH), r)
            fun band(range: ClosedFloatingPointRange<Double>, color: Color) {
                val lo = Averages.scalePosition(range.start) * size.width
                val hi = Averages.scalePosition(range.endInclusive) * size.width
                drawRoundRect(color, Offset(lo, top), Size(hi - lo, barH), r)
            }
            band(diabetes, YELLOW_BAND)   // wider, behind
            band(typical, GREEN_BAND)     // on top
            // average ± SD: a mauve bracket around the marker (where about ⅔ of the readings were).
            if (value != null && sd != null) {
                val lo = Averages.scalePosition(value - sd) * size.width
                val hi = Averages.scalePosition(value + sd) * size.width
                val sw = 1.5.dp.toPx()
                drawRoundRect(Mauve.copy(alpha = 0.14f), Offset(lo, 1.dp.toPx()), Size(hi - lo, barArea - 2.dp.toPx()), CornerRadius(4.dp.toPx()))
                drawRoundRect(Mauve, Offset(lo + sw / 2, 1.dp.toPx() + sw / 2), Size(hi - lo - sw, barArea - 2.dp.toPx() - sw),
                    CornerRadius(4.dp.toPx()), style = Stroke(sw))
            }
            if (value != null) {
                val w = 4.dp.toPx()
                val x = (Averages.scalePosition(value) * size.width).coerceIn(w / 2, size.width - w / 2)
                drawRoundRect(marker, Offset(x - w / 2, 0f), Size(w, barArea), CornerRadius(w / 2, w / 2))
            }
            val style = TextStyle(fontSize = 9.sp, color = scaleColor)
            for (v in Averages.SCALE_MIN.toInt()..Averages.SCALE_MAX.toInt()) {
                val x = Averages.scalePosition(v.toDouble()) * size.width
                // Small notch under the bar, then the number (ends kept inside the card).
                drawLine(scaleColor, Offset(x, top + barH + 1.dp.toPx()), Offset(x, top + barH + 4.dp.toPx()), 1.dp.toPx())
                val t = measurer.measure("$v", style)
                val lx = (x - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
                drawText(t, topLeft = Offset(lx, size.height - t.size.height))
            }
        }
    }
}

private fun bandColor(b: CvBand) = when (b) {
    CvBand.GOOD -> CvGood
    CvBand.BORDERLINE -> CvBorderline
    CvBand.HIGH -> CvHigh
}

/**
 * SD and CV of the last 24 h as chips with a word, coloured like the Variability page (CV: < 36 %
 * stable · 36–40 % borderline · > 40 % large swings; SD: < 2.0 steady · 2.0–3.0 moderate · > 3.0
 * large, the dashboard's rule of thumb), and the ± SD range on the right with the bracket's symbol.
 * Colours are decided on the shown numbers (CV whole %, SD 1 decimal) so number and colour agree.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpreadRow(stat: AverageStat) {
    val mean = stat.mmol ?: return
    val sd = stat.sdMmol ?: return
    val cv = stat.cv?.roundToInt() ?: return
    val sdShown = (sd * 10).roundToInt() / 10.0
    val sdB = sdBand(sdShown)
    val cvB = CvBand.of(cv.toDouble())
    val sdWord = when (sdB) { CvBand.GOOD -> "steady"; CvBand.BORDERLINE -> "moderate"; CvBand.HIGH -> "large" }
    val cvWord = when (cvB) { CvBand.GOOD -> "stable"; CvBand.BORDERLINE -> "borderline"; CvBand.HIGH -> "large\u00A0swings" }
    Row(verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Chip("SD\u00A0${sdShown.one()} $sdWord", bandColor(sdB))
            Chip("CV\u00A0$cv\u00A0% $cvWord", bandColor(cvB))
        }
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 12.dp, height = 9.dp).background(Mauve.copy(alpha = 0.14f), RoundedCornerShape(2.dp))
                .border(1.5.dp, Mauve, RoundedCornerShape(2.dp)))
            Text(" ${(mean - sd).mmolText()}–${(mean + sd).mmolText()}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Chip(text: String, color: Color) = Text(
    text,
    Modifier.background(color, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 1.dp),
    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = OnRange,
)
