package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.stats.GlucoseDelta
import com.example.linxlogger.ui.theme.ChangeBarBackground
import com.example.linxlogger.ui.theme.ChangeFast
import com.example.linxlogger.ui.theme.ChangeMarker
import com.example.linxlogger.ui.theme.ChangeStable
import com.example.linxlogger.ui.theme.ChangeVeryFast
import com.example.linxlogger.ui.theme.ChangeChanging

fun deltaColor(band: DeltaBand): Color = when (band) {
    DeltaBand.STABLE -> ChangeStable
    DeltaBand.CHANGING -> ChangeChanging
    DeltaBand.FAST -> ChangeFast
    DeltaBand.VERY_FAST -> ChangeVeryFast
}

/** Bar scale: +3.0 at the top, −2.0 at the bottom; values beyond stop at the ends. */
private const val BAR_TOP = 3.0
private const val BAR_BOTTOM = -2.0
/** The coloured sections of the bar, top to bottom: (upper, lower, band). */
private val BAR_SECTIONS = listOf(
    Triple(3.0, 2.5, DeltaBand.VERY_FAST),
    Triple(2.5, 1.5, DeltaBand.FAST),
    Triple(1.5, 0.5, DeltaBand.CHANGING),
    Triple(0.5, -0.5, DeltaBand.STABLE),
    Triple(-0.5, -1.0, DeltaBand.CHANGING),
    Triple(-1.0, -1.5, DeltaBand.FAST),
    Triple(-1.5, -2.0, DeltaBand.VERY_FAST),
)

/**
 * 15-minute change on the glucose card (plan B4, 2026-12-06): the signed number in the card's text
 * colour with "mmol/L" under it, and a small vertical colour bar (transparent background) with a
 * white pointer on its left showing where the change sits.
 */
@Composable
fun ChangeIndicator(delta: Double, textColor: Color, secondaryText: Color, modifier: Modifier = Modifier) {
    val text = GlucoseDelta.text(delta)
    Row(
        modifier = modifier.semantics { contentDescription = "Change in 15 minutes: $text mmol/L" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(horizontalAlignment = Alignment.End) {
            Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = textColor, lineHeight = 24.sp)
            Text("mmol/L", fontSize = 11.sp, color = secondaryText, lineHeight = 13.sp)
        }
        ChangeBar(delta)
    }
}

@Composable
private fun ChangeBar(delta: Double) {
    Box(Modifier.padding(vertical = 5.dp)) {
        Canvas(Modifier.size(width = 16.dp, height = 52.dp)) {
            val barW = 6.dp.toPx()
            val barX = size.width - barW
            fun y(v: Double) = ((BAR_TOP - v.coerceIn(BAR_BOTTOM, BAR_TOP)) / (BAR_TOP - BAR_BOTTOM) * size.height).toFloat()

            // Colour sections, clipped to a pill so the ends are round.
            val pill = Path().apply {
                addRoundRect(RoundRect(Rect(Offset(barX, 0f), Size(barW, size.height)), CornerRadius(barW / 2)))
            }
            clipPath(pill) {
                for ((hi, lo, band) in BAR_SECTIONS) {
                    drawRect(deltaColor(band), Offset(barX, y(hi)), Size(barW, y(lo) - y(hi)))
                }
            }
            // Zero line: thin dark line across the bar.
            drawRect(ChangeBarBackground, Offset(barX, y(0.0) - 0.5.dp.toPx()), Size(barW, 1.dp.toPx()))

            // Marker: white line across the bar + pointer on its left, pointing right.
            val my = y(delta)
            val lineH = 2.dp.toPx()
            drawRect(ChangeMarker, Offset(barX - 1.dp.toPx(), my - lineH / 2), Size(barW + 2.dp.toPx(), lineH))
            val tip = barX - 2.dp.toPx()
            val half = 4.5.dp.toPx()
            val path = Path().apply {
                moveTo(tip, my)
                lineTo(tip - 7.dp.toPx(), my - half)
                lineTo(tip - 7.dp.toPx(), my + half)
                close()
            }
            drawPath(path, ChangeMarker)
        }
    }
}
