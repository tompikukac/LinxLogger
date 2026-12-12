package com.example.linxlogger.wear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType

/**
 * M20d: the last 3 h as a wide picture for the LinxLogger watch face's lower half — edge to edge,
 * transparent background, the phone's chart look: 3.9–7.8 band at 14 %, 7.8–10.0 at 7 %, line in the range
 * colours, dashed marks at −2 h / −1 h, the newest point as a dot. The time axis is fitted between the round screen's
 * edges at the oldest and newest point's height, so the newest point never falls off the screen. 15 min after the reading the same picture
 * is shown in grey (the timeline's "no data" entry), so an old curve never looks current.
 *
 * Sent as a SMALL_IMAGE of the PHOTO kind (full colour, any size): the Galaxy Watch's complication service refuses
 * PHOTO_IMAGE as a watch face's default ("Unexpected complication data type PHOTO_IMAGE", 2026-12-12).
 */
class GraphComplication : GlucoseDataSource() {
    override val type = ComplicationType.SMALL_IMAGE

    override fun current(d: WatchData) =
        image(render(GlucoseStore.history(this), d.timeMillis, grey = false), "Glucose over the last 3 hours, now ${d.text} mmol/L")

    override fun noData(): SmallImageComplicationData {
        val history = GlucoseStore.history(this)
        val end = history.lastOrNull()?.timeMillis ?: 0L
        return image(render(history, end, grey = true), "No current glucose reading")
    }

    override fun preview() = image(render(PREVIEW, PREVIEW.last().timeMillis, grey = false), "Glucose 3 h graph")

    private fun image(bitmap: Bitmap, description: String) =
        SmallImageComplicationData.Builder(
            SmallImage.Builder(Icon.createWithBitmap(bitmap), SmallImageType.PHOTO).build(),
            text(description),
        ).build()

    private fun render(points: List<History.Point>, endMillis: Long, grey: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        if (points.isEmpty()) return bitmap
        val canvas = Canvas(bitmap)
        // The time axis runs from screen edge to screen edge at the height of the oldest and the newest point,
        // so the whole 3 h — and the newest point with its dot — stay inside the round screen.
        val bottom = HEIGHT - BOTTOM_PAD
        val yOf = Sparkline.layout(points, endMillis, 0f, TOP_PAD, WIDTH.toFloat(), bottom).yOf   // y doesn't depend on x
        val shown = points.filter { it.timeMillis > endMillis - History.SPAN_MS && it.timeMillis <= endMillis }
        val left = shown.firstOrNull()?.let { RoundFace.edges(SLOT_TOP + yOf(it.mmol), EDGE_MARGIN).first } ?: 0f
        val right = shown.lastOrNull()?.let { RoundFace.edges(SLOT_TOP + yOf(it.mmol), DOT_R + EDGE_MARGIN).second }
            ?: (WIDTH - DOT_R - EDGE_MARGIN)
        val l = Sparkline.layout(points, endMillis, left, TOP_PAD, right, bottom)

        canvas.drawRect(0f, l.yOf(7.8), WIDTH.toFloat(), l.yOf(3.9), Paint().apply { color = 0x24A9C4B0 })   // 14 %
        canvas.drawRect(0f, l.yOf(10.0), WIDTH.toFloat(), l.yOf(7.8), Paint().apply { color = 0x12A9C4B0 })  // 7 %
        val mark = Paint().apply {
            color = 0xFF3A3439.toInt(); strokeWidth = 1.5f; style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(3f, 6f), 0f)
        }
        for (k in 1..2) {
            val x = left + (right - left) * k / 3f   // −2 h, −1 h
            canvas.drawLine(x, 0f, x, HEIGHT.toFloat(), mark)
        }

        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3.6f; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
        for (s in l.segments) { line.color = if (grey) GREY else s.colour; canvas.drawLine(s.x1, s.y1, s.x2, s.y2, line) }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((x, y) in l.dots) { dot.color = if (grey) GREY else (l.lastColour ?: GREY); canvas.drawCircle(x, y, 2.5f, dot) }

        val last = points.last()
        if (last.timeMillis <= endMillis) {
            val y = l.yOf(last.mmol)
            dot.color = 0xFF000000.toInt(); canvas.drawCircle(right, y, DOT_R + 2f, dot)
            dot.color = if (grey) GREY else Sparkline.colourOf(last.mmol); canvas.drawCircle(right, y, DOT_R, dot)
        }
        return bitmap
    }

    companion object {
        /** Same size as the watch face's graph slot (450-px face coordinates). */
        private const val WIDTH = 450
        private const val HEIGHT = 164
        private const val TOP_PAD = 14f
        private const val BOTTOM_PAD = 24f
        private const val DOT_R = 6f
        private const val EDGE_MARGIN = 4f
        /** Where the watch face puts this picture (its graph slot's y, make_watchface.py GRAPH). */
        private const val SLOT_TOP = 278f
        private const val GREY = 0xFF5A5560.toInt()
        private val PREVIEW = (0..36).map { i ->
            History.Point(1_000_000_000L + i * 5 * 60_000L, 7.5 + 3.5 * kotlin.math.sin((i - 8) / 7.0))
        }
    }
}
