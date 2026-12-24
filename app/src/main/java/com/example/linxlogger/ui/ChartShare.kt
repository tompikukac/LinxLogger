package com.example.linxlogger.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.example.linxlogger.ble.GlucoseReading
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shares a picture of the chart as it is on screen (2026-12-24), with a two-line [caption] above it: saved as cache/shared/glucose-chart.png
 * (overwritten each time, never backed up), handed to the share sheet through the app's FileProvider with a
 * one-off read grant. Nothing is sent anywhere unless the user picks a target.
 */
object ChartShare {
    /** Two caption lines above the shared chart: what time span it shows, and the unit / latest value. */
    data class Caption(val title: String, val subtitle: String)

    /** Caption colours, from the theme (the picture's background is the screen's). */
    data class Colors(val background: Int, val title: Int, val subtitle: Int)

    /**
     * Caption for a picture of the chart showing [startMs]…[endMs] (2026-12-24): the receiver sees it later and
     * without the app, so always the full date, the time span and the unit. Same day "Thu 24 Dec 2026, 21:10 – 23:10";
     * over midnight "23 Dec 21:10 – 24 Dec 2026 02:10"; more than a day "11 Dec – 24 Dec 2026". When the chart is
     * live, the subtitle carries the latest reading ("Latest 6.0 mmol/L at 23:10"); moved back in time only "mmol/L".
     */
    fun caption(startMs: Long, endMs: Long, live: Boolean, latest: GlucoseReading?, tz: TimeZone, locale: Locale): Caption {
        fun fmt(p: String) = SimpleDateFormat(p, locale).apply { timeZone = tz }
        val dayKey = fmt("yyyyMMdd")
        val time = fmt("HH:mm")
        val title = when {
            endMs - startMs > 24 * ChartViewport.HOUR_MS ->
                "${fmt("d MMM").format(startMs)} – ${fmt("d MMM yyyy").format(endMs)}"
            dayKey.format(startMs) == dayKey.format(endMs) ->
                "${fmt("EEE d MMM yyyy").format(endMs)}, ${time.format(startMs)} – ${time.format(endMs)}"
            else -> "${fmt("d MMM HH:mm").format(startMs)} – ${fmt("d MMM yyyy HH:mm").format(endMs)}"
        }
        val subtitle = if (live && latest != null) {
            "Latest ${latest.record.mmol.mmolText()} mmol/L at ${time.format(latest.epochMillis)} · LinxLogger"
        } else {
            "mmol/L · LinxLogger"
        }
        return Caption(title, subtitle)
    }

    suspend fun share(context: Context, image: ImageBitmap, caption: Caption, colors: Colors) {
        val density = context.resources.displayMetrics.density
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, "glucose-chart.png")
            // A copy in a plain config: the captured bitmap may be a hardware one.
            val chart = image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            val bitmap = withCaption(chart, caption, colors, density)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)   // lets the share sheet show a preview
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share chart").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** The chart with a header band above it: [caption] in two lines on the background colour. */
    private fun withCaption(chart: Bitmap, caption: Caption, colors: Colors, density: Float): Bitmap {
        val pad = 14 * density
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.title; textSize = 16 * density; typeface = Typeface.DEFAULT_BOLD
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.subtitle; textSize = 13 * density }
        val titleH = titlePaint.fontMetrics.let { it.descent - it.ascent }
        val subH = subPaint.fontMetrics.let { it.descent - it.ascent }
        val header = (pad + titleH + 4 * density + subH + pad / 2).toInt()
        val out = Bitmap.createBitmap(chart.width, chart.height + header, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(colors.background)
        var y = pad - titlePaint.fontMetrics.ascent
        canvas.drawText(caption.title, pad, y, titlePaint)
        y += titlePaint.fontMetrics.descent + 4 * density - subPaint.fontMetrics.ascent
        canvas.drawText(caption.subtitle, pad, y, subPaint)
        canvas.drawBitmap(chart, 0f, header.toFloat(), null)
        return out
    }
}

/** Shares [layer] (the chart as drawn) with a caption for [viewport] and the latest of [readings]. */
internal suspend fun shareChart(
    context: android.content.Context,
    layer: androidx.compose.ui.graphics.layer.GraphicsLayer,
    viewport: ChartViewport,
    readings: List<com.example.linxlogger.ble.GlucoseReading>,
    colors: ChartShare.Colors,
) {
    val now = System.currentTimeMillis()
    val caption = ChartShare.caption(
        viewport.start(now), viewport.end(now), viewport.isLive, readings.maxByOrNull { it.epochMillis },
        java.util.TimeZone.getDefault(), java.util.Locale.getDefault(),
    )
    ChartShare.share(context, layer.toImageBitmap(), caption, colors)
}

/** Caption colours from the theme, on [background] (the colour the chart is drawn on). */
@androidx.compose.runtime.Composable
internal fun shareColors(background: androidx.compose.ui.graphics.Color) = ChartShare.Colors(
    background.toArgb(),
    MaterialTheme.colorScheme.onSurface.toArgb(),
    MaterialTheme.colorScheme.onSurfaceVariant.toArgb(),
)
