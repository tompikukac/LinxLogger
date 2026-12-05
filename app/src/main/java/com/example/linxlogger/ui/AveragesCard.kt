package com.example.linxlogger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.stats.AverageStat
import com.example.linxlogger.stats.Averages
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.ui.theme.TargetBand

/**
 * 24 h average and overnight (03–07) average, each on a small 3–10 mmol/L scale with the
 * range typical without diabetes shaded and a marker at the value (layout "D", 2026-12-05).
 */
@Composable
fun AveragesCard(averages: GlucoseAverages) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AverageBar("Average · last 24 h", averages.day, Averages.DAY_TYPICAL)
            AverageBar("Overnight · 03–07", averages.night, Averages.NIGHT_TYPICAL)
            Text(
                "Shaded = typical without diabetes",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun AverageBar(label: String, stat: AverageStat?, typical: ClosedFloatingPointRange<Double>) {
    val value = stat?.mmol
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val marker = MaterialTheme.colorScheme.onSurface
    val band = TargetBand.copy(alpha = 0.35f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                label, Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (value != null) {
                Text(value.mmolText(), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(" mmol/L", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    if (stat == null) "…" else "not enough data yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Canvas(Modifier.fillMaxWidth().height(16.dp)) {
            val barH = 10.dp.toPx()
            val top = (size.height - barH) / 2
            val r = CornerRadius(barH / 2, barH / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, barH), r)
            val lo = Averages.scalePosition(typical.start) * size.width
            val hi = Averages.scalePosition(typical.endInclusive) * size.width
            drawRoundRect(band, Offset(lo, top), Size(hi - lo, barH), r)
            if (value != null) {
                val w = 4.dp.toPx()
                val x = (Averages.scalePosition(value) * size.width).coerceIn(w / 2, size.width - w / 2)
                drawRoundRect(marker, Offset(x - w / 2, 0f), Size(w, size.height), CornerRadius(w / 2, w / 2))
            }
        }
    }
}
