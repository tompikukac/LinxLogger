package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ble.Trend
import java.util.*

// The current-value card at the top of the Glucose tab (split from GlucoseScreen.kt, M15 item 17).

@Composable
fun GlucoseCard(
    readings: List<GlucoseReading>,
    session: SessionInfo?,
    style: MeasurementStyle,
    /**
     * One slim row (2026-12-24): landscape Glucose page (design E2) and the full-screen chart — value, arrow,
     * "mmol/L · just now · 14 days left" on one line, the 15-min change at the right.
     */
    compact: Boolean = false,
    /** False: only as wide as its content (full-screen chart header). */
    fillWidth: Boolean = true,
) {
    val latest = readings.lastOrNull()
    // Conditions from the latest record and from the live CGM Status, deduplicated
    val warnings = remember(latest, session) {
        ((latest?.record?.annunciation?.messages ?: emptyList()) +
            (session?.status?.messages ?: emptyList())).distinct()
    }
    val trend = remember(readings) {
        Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
    }
    // 15-minute change next to the value (null without a reading 13–17 min earlier, or severe).
    val delta = remember(readings) {
        com.example.linxlogger.stats.GlucoseDelta.of(readings.takeLast(30).map {
            com.example.linxlogger.stats.DeltaPoint(it.epochMillis, it.mmol, it.record.annunciation.isSevere)
        })
    }
    // Sensor time left, refreshed every 30 s ("3 hrs left" must tick over on time).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    val timeLeft = com.example.linxlogger.stats.SensorTimeLeft.of(session?.endsAtMillis, now)
    // Card colour by glucose range; grey when the value is old or the sensor reports a fault.
    val cardColor = style.container ?: MaterialTheme.colorScheme.surfaceContainerHighest
    val textColor = style.content ?: MaterialTheme.colorScheme.onSurface
    val secondaryText = lerp(cardColor, textColor, 0.72f)

    Card(
        modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
        colors = CardDefaults.cardColors(containerColor = cardColor, contentColor = textColor)
    ) {
      Column(
          modifier = if (compact) Modifier.padding(horizontal = 16.dp, vertical = 6.dp) else Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 8.dp),
      ) {
        Row(
            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (latest == null) {
                Text("— mmol/L", style = MaterialTheme.typography.headlineMedium)
            } else {
                Text(latest.mmol.mmolText(), fontSize = if (compact) 40.sp else 48.sp, fontWeight = FontWeight.Bold, color = textColor)
                // Next to the value, centred on it. No arrow on old data: the trend would be stale too.
                if (!style.stale) TrendArrow(trend, textColor, size = if (compact) 36.dp else 44.dp)
                if (compact) {
                    val age = if (style.ageMin == 0L) "just now" else "${style.ageMin} min ago"
                    Column {
                        Text("mmol/L", style = MaterialTheme.typography.titleSmall, color = textColor)
                        Text(
                            age + (timeLeft?.let { " · ${it.text}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (timeLeft?.urgent == true) textColor else secondaryText,
                            fontWeight = if (timeLeft?.urgent == true) FontWeight.Bold else null,
                            maxLines = 1,
                        )
                    }
                } else Column {
                    Text("mmol/L", style = MaterialTheme.typography.titleMedium, color = textColor)
                    Text(
                        if (style.ageMin == 0L) "just now" else "${style.ageMin} min ago",
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText
                    )
                    // Sensor time left on its own line; bold in the full text colour in the last 24 h.
                    if (timeLeft != null) {
                        Text(
                            timeLeft.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (timeLeft.urgent) textColor else secondaryText,
                            fontWeight = if (timeLeft.urgent) FontWeight.Bold else null,
                        )
                    }
                }
                // Right edge: change over 15 min. Hidden on old data, like the trend arrow.
                if (!style.stale && delta != null) {
                    if (fillWidth) Spacer(Modifier.weight(1f)) else Spacer(Modifier.width(8.dp))
                    ChangeIndicator(delta, textColor, secondaryText, cardColor)
                }
            }
        }
        for (w in warnings) {
            Text("⚠ $w", style = MaterialTheme.typography.bodyMedium, color = textColor)
        }
      }
    }
}
