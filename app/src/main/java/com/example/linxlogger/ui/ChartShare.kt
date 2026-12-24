package com.example.linxlogger.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shares a picture of the chart as it is on screen (2026-12-24): saved as cache/shared/glucose-chart.png
 * (overwritten each time, never backed up), handed to the share sheet through the app's FileProvider with a
 * one-off read grant. Nothing is sent anywhere unless the user picks a target.
 */
object ChartShare {
    suspend fun share(context: Context, image: ImageBitmap) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, "glucose-chart.png")
            // A copy in a plain config: the captured bitmap may be a hardware one.
            val bitmap = image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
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
}
