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
import com.example.linxlogger.ui.theme.RangeInRange
import com.example.linxlogger.ui.theme.RangeUpper

/**
 * 24 h average and overnight (03–07) average, each on a small 3–10 mmol/L scale with the
 * range typical without diabetes shaded green over the target with diabetes in yellow, and a
 * marker at the value (layout "D", 2026-12-05; colour-coded 2026-12-06).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AveragesCard(averages: GlucoseAverages) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AverageBar("Average · last 24 h", averages.day, Averages.DAY_TYPICAL, Averages.DAY_DIABETES_TARGET)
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
) {
    val value = stat?.mmol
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
