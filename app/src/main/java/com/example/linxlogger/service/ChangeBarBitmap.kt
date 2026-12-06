package com.example.linxlogger.service

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.toArgb
import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.ui.deltaColor
import com.example.linxlogger.ui.theme.ChangeBarBackground
import com.example.linxlogger.ui.theme.ChangeMarker

/**
 * The 15-min change bar for the notification, as a bitmap (RemoteViews can't draw shapes).
 * Same look as the app's `ChangeIndicator`: +3.0 top … −2.0 bottom, dark zero line, white marker
 * line with the pointer on the left. 16 × 36 dp.
 */
object ChangeBarBitmap {
    private const val TOP = 3.0
    private const val BOTTOM = -2.0
    private val SECTIONS = listOf(
        Triple(3.0, 2.5, DeltaBand.VERY_FAST), Triple(2.5, 1.5, DeltaBand.FAST),
        Triple(1.5, 0.5, DeltaBand.CHANGING), Triple(0.5, -0.5, DeltaBand.STABLE),
        Triple(-0.5, -1.0, DeltaBand.CHANGING), Triple(-1.0, -1.5, DeltaBand.FAST),
        Triple(-1.5, -2.0, DeltaBand.VERY_FAST),
    )

    fun draw(context: Context, delta: Double, widthDp: Float = 16f, heightDp: Float = 36f): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (widthDp * d).toInt()
        val h = (heightDp * d).toInt()
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val barW = 5f * d
        val barX = w - barW
        val inset = 2f * d                   // room for the marker at the very ends
        val barH = h - 2 * inset
        fun y(v: Double) = inset + ((TOP - v.coerceIn(BOTTOM, TOP)) / (TOP - BOTTOM) * barH).toFloat()

        c.withSave {
            val pill = Path().apply { addRoundRect(RectF(barX, inset, barX + barW, inset + barH), barW / 2, barW / 2, Path.Direction.CW) }
            c.clipPath(pill)
            for ((hi, lo, band) in SECTIONS) {
                paint.color = deltaColor(band).toArgb()
                c.drawRect(barX, y(hi), barX + barW, y(lo), paint)
            }
            paint.color = ChangeBarBackground.toArgb()
            c.drawRect(barX, y(0.0) - 0.5f * d, barX + barW, y(0.0) + 0.5f * d, paint)
        }

        val my = y(delta)
        paint.color = ChangeMarker.toArgb()
        c.drawRect(barX - 1f * d, my - 1f * d, w.toFloat(), my + 1f * d, paint)
        val tip = barX - 1.5f * d
        val half = 3.5f * d
        c.drawPath(Path().apply {
            moveTo(tip, my); lineTo(tip - 6f * d, my - half); lineTo(tip - 6f * d, my + half); close()
        }, paint)
        return bmp
    }
}
