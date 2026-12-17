package com.example.linxlogger.wear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * For the LinxLogger face: a transparent picture over the value area that shows how old the value is and why
 * ([FaceStatus]; sketches S1–S6, 2026-12-17) — a dark veil over the value (and, once it is ≥ 15 min old, over the
 * change number and the whole change arc with its pointer — user 2026-12-17: until then the arc shows the latest change),
 * the amber "32m old" / red "SENSOR ENDED" tag, the reason line, "Warming up" in place of the value. A picture, not
 * numbers the face switches on: the Galaxy face runtime stopped drawing slots that switched Condition branches this
 * way (see [GlucoseDataSource]). A timeline switches it at 5 / 15 min; the watch also asks every 5 min (manifest), which
 * advances the age and notices "Phone out of reach" without a message from the phone.
 * Covers face y [TOP]…[TOP] + [HEIGHT], full width (from the top: the change arc reaches y ≈ 15) — make_watchface.py's
 * STATUS box must match.
 */
class StatusComplication : GlucoseDataSource() {
    override val type = ComplicationType.SMALL_IMAGE
    override fun current(d: WatchData) = null
    override fun noData() = image(FaceStatus.Shown(FaceStatus.NONE), 0L)
    override fun preview() = image(FaceStatus.Shown(FaceStatus.OLD, FaceStatus.Tag.Fixed("32m old"), FaceStatus.Reason.Text("No new reading")), 0L)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        if (request.complicationType != type) return null
        val d = GlucoseStore.load(this)
        val now = System.currentTimeMillis()
        val reachable = phoneReachable()
        val times = FaceStatus.changesAt(d, now)
        val entries = times.mapIndexed { i, t ->
            val end = times.getOrNull(i + 1) ?: Instant.ofEpochMilli(t).plus(3650, ChronoUnit.DAYS).toEpochMilli()
            TimelineEntry(TimeInterval(Instant.ofEpochMilli(t), Instant.ofEpochMilli(end)), image(FaceStatus.of(d, t, reachable), t))
        }
        return ComplicationDataTimeline(image(FaceStatus.of(d, now, reachable), now), entries)
    }

    /** A connected node = the phone (the watch's only peer). Unknown ⇒ assume reachable (no false alarm). */
    private suspend fun phoneReachable(): Boolean = withContext(Dispatchers.IO) {
        runCatching { Tasks.await(Wearable.getNodeClient(this@StatusComplication).connectedNodes, 5, TimeUnit.SECONDS).isNotEmpty() }
            .getOrDefault(true)
    }

    private fun image(s: FaceStatus.Shown, atMillis: Long): SmallImageComplicationData {
        val reason = reasonText(s.reason, atMillis)
        return SmallImageComplicationData.Builder(
            SmallImage.Builder(Icon.createWithBitmap(render(s, atMillis)), SmallImageType.PHOTO).build(),
            text(listOfNotNull(tagText(s.tag, atMillis), reason).joinToString(" · ").ifEmpty { "Glucose is current" }),
        ).build()
    }

    private fun tagText(t: FaceStatus.Tag?, atMillis: Long) = when (t) {
        is FaceStatus.Tag.Age -> FaceStatus.ageText(t.sinceMillis, atMillis)
        is FaceStatus.Tag.Fixed -> t.text
        null -> null
    }

    private fun reasonText(r: FaceStatus.Reason?, atMillis: Long) = when (r) {
        is FaceStatus.Reason.Text -> r.text
        is FaceStatus.Reason.FirstReading -> "First reading ${r.clock} · ${FaceStatus.inMinutes(r.atMillis, atMillis)}"
        null -> null
    }

    private fun render(s: FaceStatus.Shown, atMillis: Long): Bitmap {
        val bmp = Bitmap.createBitmap(450, HEIGHT, Bitmap.Config.ARGB_8888)
        if (s.code == FaceStatus.NONE) return bmp
        val c = Canvas(bmp)
        fun rect(x: Float, y: Float, w: Float, h: Float) = RectF(x, y - TOP, x + w, y - TOP + h)
        val veil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        // the value + age area (the face's PILL) and, once the value is old, the change number on the left
        val strong = s.code != FaceStatus.REASON
        veil.alpha = when (s.code) { FaceStatus.NEW_SENSOR -> 255; FaceStatus.REASON -> 150; else -> 185 }
        c.drawRoundRect(rect(92f, 248f, 266f, 76f), 22f, 22f, veil)
        if (strong) {
            c.drawRoundRect(rect(28f, 196f, 96f, 52f), 14f, 14f, veil)
            // the change arc (face angles −100°…−22° from 12 o'clock, bar r 204–220, pointer from r 189) + its round caps
            val band = Paint(veil).apply { style = Paint.Style.STROKE; strokeWidth = ARC_R_OUT - ARC_R_IN; strokeCap = Paint.Cap.ROUND }
            val r = (ARC_R_IN + ARC_R_OUT) / 2
            c.drawArc(RectF(225f - r, 225f - TOP - r, 225f + r, 225f - TOP + r), -100f - 90f, 78f, false, band)
        }

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        if (s.code == FaceStatus.NEW_SENSOR) {
            text.apply { textSize = 40f; typeface = Typeface.DEFAULT_BOLD; color = AMBER }
            c.drawText(tagText(s.tag, atMillis) ?: "", 225f, 300f - TOP, text)
        } else tagText(s.tag, atMillis)?.let { tag ->
            val r = rect(137f, 308f, 176f, 28f)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (s.code == FaceStatus.ENDED) RED else AMBER }
            c.drawRoundRect(r, 14f, 14f, fill)
            c.drawRoundRect(r, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.BLACK })
            text.apply { textSize = 17f; typeface = Typeface.DEFAULT_BOLD; color = DARK; letterSpacing = 0.04f }
            c.drawText(tag, 225f, r.centerY() + 6f, text)
        }
        reasonText(s.reason, atMillis)?.let { line ->
            text.apply {
                textSize = 18f; letterSpacing = 0f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                color = if (s.code == FaceStatus.REASON) MUTED else LIGHT
                setShadowLayer(4f, 0f, 0f, Color.BLACK)
            }
            c.drawText(line, 225f, 359f - TOP, text)
        }
        return bmp
    }

    companion object {
        const val TOP = 0
        const val HEIGHT = 380
        private const val ARC_R_IN = 186f   // inside the pointer's tip (r 189)
        private const val ARC_R_OUT = 222f  // outside the bar's notch (r 220)
        private val AMBER = Color.parseColor("#E8D58C")
        private val RED = Color.parseColor("#F0646C")
        private val DARK = Color.parseColor("#1E1A1C")
        private val MUTED = Color.parseColor("#9A929C")
        private val LIGHT = Color.parseColor("#E8DCE1")
    }
}
