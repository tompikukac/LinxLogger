package com.example.linxlogger.wear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType

/**
 * Experiment (user, 2026-12-11): the last 3 h as a small picture for slots that accept a SMALL_IMAGE — line in the
 * phone's range colours, the 3.9–10.0 band faintly shaded, the newest point as a dot. Drawn on the watch from its
 * own history (GlucoseStore); 15 min after the reading it turns into "--" like the others.
 */
class SparklineComplication : GlucoseDataSource() {
    override val type = ComplicationType.SMALL_IMAGE

    override fun current(d: WatchData) =
        image(render(GlucoseStore.history(this), d.timeMillis), "Glucose over the last 3 hours, now ${d.text} mmol/L")

    override fun noData() = image(render(emptyList(), 0L), "No current glucose reading")

    override fun preview() = image(render(PREVIEW, PREVIEW.last().timeMillis), "Glucose 3 h graph")

    private fun image(bitmap: Bitmap, description: String) = SmallImageComplicationData.Builder(
        SmallImage.Builder(Icon.createWithBitmap(bitmap), SmallImageType.PHOTO).build(),
        text(description),
    ).build()

    private fun render(points: List<History.Point>, endMillis: Long): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (points.isEmpty()) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCCCCDC.toInt(); textSize = SIZE * 0.3f; textAlign = Paint.Align.CENTER }
            canvas.drawText(WatchData.NO_DATA, SIZE / 2f, SIZE / 2f + p.textSize / 3, p)
            return bitmap
        }
        val pad = SIZE * 0.16f   // round slots crop the corners
        val l = Sparkline.layout(points, endMillis, SIZE, pad)
        val band = Paint().apply { color = 0x24A9C4B0 }   // 3.9–10.0 at 14 %
        canvas.drawRect(pad, l.yOf(10.0), SIZE - pad, l.yOf(3.9), band)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = SIZE * 0.035f; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
        for (s in l.segments) { line.color = s.colour; canvas.drawLine(s.x1, s.y1, s.x2, s.y2, line) }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((x, y) in l.dots) { dot.color = l.lastColour ?: 0xFFCCCCDC.toInt(); canvas.drawCircle(x, y, SIZE * 0.025f, dot) }
        // newest point, bigger
        val last = points.last()
        if (last.timeMillis <= endMillis) {
            dot.color = Sparkline.colourOf(last.mmol)
            canvas.drawCircle(SIZE - pad, l.yOf(last.mmol), SIZE * 0.05f, dot)
        }
        return bitmap
    }

    companion object {
        private const val SIZE = 120
        private val PREVIEW = (0..36).map { i ->
            History.Point(1_000_000_000L + i * 5 * 60_000L, 6.5 + 2.5 * kotlin.math.sin(i / 6.0))
        }
    }
}
