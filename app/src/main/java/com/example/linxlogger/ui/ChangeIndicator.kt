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
import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.stats.GlucoseDelta
import com.example.linxlogger.ui.theme.ChangeFast
import com.example.linxlogger.ui.theme.ChangeLevel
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

/** Bar scale: +3.0 at the top, −2.0 at the bottom; values beyond stop at the ends. */
private const val BAR_TOP = 3.0
private const val BAR_BOTTOM = -2.0
/**
 * Design D (user, 2026-12-17): only green → red, no yellow — green around 0 (±0.35), full red from +2.4 / −1.7
 * (falling turns red sooner, as the bands do), a smooth blend in between.
 */
private val BAR_GRADIENT = listOf(
    3.0 to ChangeVeryFast, 2.4 to ChangeVeryFast, 0.35 to ChangeStable,
    -0.35 to ChangeStable, -1.7 to ChangeVeryFast, -2.0 to ChangeVeryFast,
)
private fun barFrac(v: Double) = ((BAR_TOP - v.coerceIn(BAR_BOTTOM, BAR_TOP)) / (BAR_TOP - BAR_BOTTOM)).toFloat()

/**
 * 15-minute change on the glucose card (plan B4, 2026-12-06; bar design D 2026-12-17): the signed number in the
 * card's text colour with "mmol/L" under it, and an upright green→red gradient bar with a thin white zero line,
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
            fun y(v: Double) = barFrac(v) * size.height

            val brush = Brush.verticalGradient(
                colorStops = BAR_GRADIENT.map { (v, c) -> barFrac(v) to c }.toTypedArray(),
                startY = 0f, endY = size.height,
            )
            drawRoundRect(brush, Offset(barX, 0f), Size(barW, size.height), CornerRadius(barW / 2))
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
