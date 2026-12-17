package com.example.linxlogger.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.example.linxlogger.stats.ChangeBarScale
import com.example.linxlogger.ui.changeBarStops
import com.example.linxlogger.ui.theme.ChangeBarBorder
import com.example.linxlogger.ui.theme.ChangeLevel
import com.example.linxlogger.ui.theme.ChangeTick
import com.example.linxlogger.ui.theme.ChangeZeroLine

/**
 * The 15-min change bar for the notification, as a bitmap (RemoteViews can't draw shapes). The same bar as the
 * app's `ChangeIndicator` (design G1 on the E scale, 2026-12-17): square mint→brick-red bar on the stretched-middle
 * scale ([ChangeBarScale], 0 in the centre) with a white border, band ticks, thin white zero line, black level line
 * edged in the notification's background colour [cardColor], no pointer. 11 × 36 dp.
 */
object ChangeBarBitmap {
    fun draw(context: Context, delta: Double, cardColor: Int, widthDp: Float = 11f, heightDp: Float = 36f): Bitmap {
        val d = context.resources.displayMetrics.density
        val w = (widthDp * d).toInt()
        val h = (heightDp * d).toInt()
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val barW = 7f * d
        val barX = 1.5f * d
        val inset = 2.5f * d                 // room for the level line at the very ends
        val barH = h - 2 * inset
        fun y(v: Double) = inset + ChangeBarScale.frac(v) * barH

        val stops = changeBarStops()
        paint.shader = LinearGradient(0f, inset, 0f, inset + barH,
            stops.map { it.second.toArgb() }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
        c.drawRect(RectF(barX, inset, barX + barW, inset + barH), paint)
        paint.shader = null
        paint.color = ChangeBarBorder.toArgb()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * d
        c.drawRect(RectF(barX - 0.5f * d, inset - 0.5f * d, barX + barW + 0.5f * d, inset + barH + 0.5f * d), paint)
        paint.style = Paint.Style.FILL
        paint.color = ChangeTick.toArgb()
        for (t in ChangeBarScale.TICKS) c.drawRect(barX + barW - 2f * d, y(t) - 0.3f * d, barX + barW, y(t) + 0.3f * d, paint)
        paint.color = ChangeZeroLine.toArgb()
        c.drawRect(barX, y(0.0) - 0.5f * d, barX + barW, y(0.0) + 0.5f * d, paint)

        // Level: black line slightly wider than the bar, edged in the background colour.
        val my = y(delta)
        val over = 1f * d
        paint.color = cardColor
        c.drawRoundRect(RectF(barX - over, my - 1.9f * d, barX + barW + over, my + 1.9f * d), 1.5f * d, 1.5f * d, paint)
        paint.color = ChangeLevel.toArgb()
        c.drawRoundRect(RectF(barX - over, my - 1.1f * d, barX + barW + over, my + 1.1f * d), 1f * d, 1f * d, paint)
        return bmp
    }
}
