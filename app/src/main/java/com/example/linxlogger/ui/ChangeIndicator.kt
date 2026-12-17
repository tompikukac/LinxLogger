package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.ChangeBarScale
import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.stats.GlucoseDelta
import com.example.linxlogger.ui.theme.ChangeFast
import com.example.linxlogger.ui.theme.ChangeLevel
import com.example.linxlogger.ui.theme.ChangeTick
import com.example.linxlogger.ui.theme.ChangeZeroLine
import com.example.linxlogger.ui.theme.ChangeStable
import com.example.linxlogger.ui.theme.ChangeVeryFast
import com.example.linxlogger.ui.theme.ChangeChanging

fun deltaColor(band: DeltaBand): Color = when (band) {
    DeltaBand.STABLE -> ChangeStable
    DeltaBand.CHANGING -> ChangeChanging
    DeltaBand.FAST -> ChangeFast
    DeltaBand.VERY_FAST -> ChangeVeryFast
}

/** Bar colours at the scale's gradient stops (design D colours on the design E scale, [ChangeBarScale]). */
internal fun changeBarStops(): Array<Pair<Float, Color>> =
    ChangeBarScale.GRADIENT.map { (v, red) -> ChangeBarScale.frac(v) to (if (red) ChangeVeryFast else ChangeStable) }.toTypedArray()

/**
 * 15-minute change on the glucose card (plan B4, 2026-12-06; bar design D + E scale 2026-12-17): the signed number
 * in the card's text colour with "mmol/L" under it, and an upright green→red gradient bar on the stretched-middle
 * scale ([ChangeBarScale], 0 in the centre, band ticks) with a thin white zero line,
 * a black level line (edged in [cardColor]) and a black pointer coming from the right.
 */
@Composable
fun ChangeIndicator(delta: Double, textColor: Color, secondaryText: Color, cardColor: Color, modifier: Modifier = Modifier) {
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
        ChangeBar(delta, cardColor)
    }
}

@Composable
private fun ChangeBar(delta: Double, cardColor: Color) {
    Box(Modifier.padding(vertical = 6.dp)) {
        Canvas(Modifier.size(width = 24.dp, height = 60.dp)) {
            val barW = 10.dp.toPx()
            val barX = 2.dp.toPx()
            fun y(v: Double) = ChangeBarScale.frac(v) * size.height

            val brush = Brush.verticalGradient(colorStops = changeBarStops(), startY = 0f, endY = size.height)
            drawRoundRect(brush, Offset(barX, 0f), Size(barW, size.height), CornerRadius(barW / 2))
            // Band limits: small dark ticks on the bar's right edge.
            for (t in ChangeBarScale.TICKS) {
                drawRect(ChangeTick, Offset(barX + barW - 2.5.dp.toPx(), y(t) - 0.3.dp.toPx()), Size(2.5.dp.toPx(), 0.6.dp.toPx()))
            }
            // Thin white line at 0.
            drawRect(ChangeZeroLine, Offset(barX, y(0.0) - 0.5.dp.toPx()), Size(barW, 1.dp.toPx()))

            // Level: black line slightly wider than the bar, with an edge in the card colour so it reads on any colour.
            val my = y(delta)
            val over = 1.5.dp.toPx()
            drawRoundRect(cardColor, Offset(barX - over, my - 2.25.dp.toPx()), Size(barW + 2 * over, 4.5.dp.toPx()), CornerRadius(2.dp.toPx()))
            drawRoundRect(ChangeLevel, Offset(barX - over, my - 1.25.dp.toPx()), Size(barW + 2 * over, 2.5.dp.toPx()), CornerRadius(1.dp.toPx()))
            // Pointer on the right, pointing left at the level.
            val tip = barX + barW + 2.5.dp.toPx()
            val half = 5.5.dp.toPx()
            val path = Path().apply {
                moveTo(tip, my)
                lineTo(tip + 8.5.dp.toPx(), my - half)
                lineTo(tip + 8.5.dp.toPx(), my + half)
                close()
            }
            drawPath(path, ChangeLevel)
        }
    }
}
