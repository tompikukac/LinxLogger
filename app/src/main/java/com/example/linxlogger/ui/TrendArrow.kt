package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.Trend

/**
 * Trend arrow drawn as a vector (Unicode arrows like ⇈ ↗ have different sizes and
 * baselines in every font, so they never lined up with the value). Same thresholds as
 * [Trend]: → steady, ↗/↘ slowly, ↑/↓, ⇈/⇊ fast; "?" when unknown.
 */
@Composable
fun TrendArrow(trend: Trend, color: Color, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    if (trend == Trend.UNKNOWN) {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Text("?", color = color, fontSize = (size.value * 0.75f).sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    Canvas(modifier.size(size)) {
        // Angle of a right-pointing arrow, in degrees (clockwise positive on screen).
        val angle = when (trend) {
            Trend.RISING_FAST, Trend.RISING -> -90f
            Trend.RISING_SLOW -> -45f
            Trend.STEADY -> 0f
            Trend.FALLING_SLOW -> 45f
            Trend.FALLING, Trend.FALLING_FAST -> 90f
            Trend.UNKNOWN -> 0f
        }
        val double = trend == Trend.RISING_FAST || trend == Trend.FALLING_FAST
        rotate(angle) {
            if (double) {
                // Two arrows side by side (perpendicular to the direction of travel).
                val shift = this.size.minDimension * 0.2f
                arrow(color, Offset(0f, -shift), scale = 0.85f)
                arrow(color, Offset(0f, shift), scale = 0.85f)
            } else {
                arrow(color, Offset.Zero, scale = 1f)
            }
        }
    }
}

/** A right-pointing arrow centred in the canvas (shaft + open head, rounded ends). */
private fun DrawScope.arrow(color: Color, offset: Offset, scale: Float) {
    val s = size.minDimension
    val stroke = s * 0.11f
    val half = s * 0.38f * scale
    val c = center + offset
    val tip = Offset(c.x + half, c.y)
    val head = s * 0.26f * scale
    drawLine(color, Offset(c.x - half, c.y), Offset(tip.x - stroke * 0.4f, c.y), stroke, StrokeCap.Round)
    val path = Path().apply {
        moveTo(tip.x - head, tip.y - head)
        lineTo(tip.x, tip.y)
        lineTo(tip.x - head, tip.y + head)
    }
    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
