package com.example.linxlogger.service

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import com.example.linxlogger.ui.ChartMath
import com.example.linxlogger.ui.GlucoseRange
import com.example.linxlogger.ui.theme.LineHigh
import com.example.linxlogger.ui.theme.LineInRange
import com.example.linxlogger.ui.theme.LineLow
import com.example.linxlogger.ui.theme.LineUpper
import com.example.linxlogger.ui.theme.LineVeryHigh
import com.example.linxlogger.ui.theme.LineVeryLow
import com.example.linxlogger.ui.theme.TargetBand
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pictures for the expanded notification (2026-12-06) — RemoteViews can't draw.
 * Drawn at most at 2× and as RGB_565 (corners painted in the notification colour) to keep the
 * notification small: bitmaps travel through Binder with every update.
 */
object NotificationBitmaps {
    private const val PANEL = 0xFF1E1A1C.toInt()
    private const val MUTED = 0xFFADA2A8.toInt()
    const val CHART_HEIGHT_DP = 96f

    private fun lineColor(r: GlucoseRange) = when (r) {
        GlucoseRange.VERY_LOW -> LineVeryLow
        GlucoseRange.LOW -> LineLow
        GlucoseRange.IN_RANGE -> LineInRange
        GlucoseRange.UPPER -> LineUpper
        GlucoseRange.HIGH -> LineHigh
        GlucoseRange.VERY_HIGH -> LineVeryHigh
    }.toArgb()

    /** Scale for the bitmaps: the screen density, capped at 2. */
    private fun scale(context: Context) = minOf(context.resources.displayMetrics.density, 2f)

    /**
     * Width available for the expanded content, estimated from the screen (shade margins,
     * app-icon column; the chart has no side padding of its own). The ImageView stretches to the exact width (fitXY).
     */
    fun contentWidthDp(context: Context): Float {
        val m = context.resources.displayMetrics
        return (m.widthPixels / m.density - 2 * 16 - 56).coerceIn(200f, 600f)
    }

    /** Last [NotificationContentBuilder.CHART_HOURS] hours: dark rounded panel, target band, line coloured by range, gaps kept. */
    fun chart(context: Context, points: List<Pair<Long, Double>>, endMillis: Long, cornerColor: Int): Bitmap {
        val s = scale(context)
        val wDp = contentWidthDp(context)
        val w = (wDp * s).toInt()
        val h = (CHART_HEIGHT_DP * s).toInt()
        val bmp = createBitmap(w, h, Bitmap.Config.RGB_565)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(cornerColor)
        p.color = PANEL
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 10 * s, 10 * s, p)

        val startMillis = endMillis - NotificationContentBuilder.CHART_HOURS * 3_600_000L
        val shown = points.filter { it.first in startMillis..endMillis }
        val (lo, hi) = ChartMath.yRange(shown.map { it.second })
        val left = 26 * s; val right = w - 8 * s; val top = 8 * s; val bottom = h - 16 * s
        fun x(t: Long) = left + (t - startMillis).toFloat() / (endMillis - startMillis) * (right - left)
        fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top)

        // Target band: 3.9–7.8 stronger, 7.8–10.0 lighter (as in the app chart).
        val band = TargetBand.toArgb() and 0x00FFFFFF
        p.color = band or (0x24 shl 24); c.drawRect(left, y(7.8), right, y(3.9), p)
        p.color = band or (0x12 shl 24); c.drawRect(left, y(10.0), right, y(7.8), p)

        p.color = MUTED
        p.textSize = 9 * s
        p.typeface = Typeface.DEFAULT
        for (v in listOf(3.9, 10.0)) c.drawText(if (v == 10.0) "10" else "3.9", 4 * s, y(v) + 3 * s, p)
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        for (t in ChartMath.timeTicks(startMillis, endMillis, 1)) {
            val label = fmt.format(Date(t))
            val tx = x(t) - p.measureText(label) / 2
            if (tx > left - 4 * s && tx + p.measureText(label) < right - 18 * s) c.drawText(label, tx, h - 4 * s, p)
        }
        p.textAlign = Paint.Align.RIGHT
        c.drawText("now", right, h - 4 * s, p)
        p.textAlign = Paint.Align.LEFT

        // Line, split at gaps and coloured by range.
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.2f * s
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        for (seg in ChartMath.segments(shown)) {
            for ((range, run) in ChartMath.rangeRuns(seg)) {
                if (run.size < 2) continue
                p.color = lineColor(range)
                val path = Path()
                run.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
                c.drawPath(path, p)
            }
        }
        p.style = Paint.Style.FILL
        shown.lastOrNull()?.let { (t, v) ->
            p.color = lineColor(GlucoseRange.of(v))
            c.drawCircle(x(t), y(v), 3.2f * s, p)
        }
        return bmp
    }
}
