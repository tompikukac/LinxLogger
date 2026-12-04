package com.example.linxlogger.service

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.Trend
import java.util.Locale

/** What the ongoing notification shows. Pure, so it can be unit-tested. */
data class NotificationContent(
    val title: String,
    val text: String,
    /** Time shown by the notification ("5m" etc.); the latest reading's time if any. */
    val whenMillis: Long?,
    /** Data is old or the link is down — rendered as a warning. */
    val stale: Boolean,
)

object NotificationContentBuilder {

    /** Readings older than this are called out as stale. */
    const val STALE_AFTER_MS = 5 * 60_000L

    fun build(state: BleState, readings: List<GlucoseReading>, nowMillis: Long): NotificationContent {
        val latest = readings.lastOrNull()
        val ageMs = latest?.let { nowMillis - it.epochMillis }
        val stale = ageMs == null || ageMs > STALE_AFTER_MS

        val trend = Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
        val value = latest?.let {
            val v = String.format(Locale.US, "%.1f", it.mmol)
            if (stale) "$v mmol/L" else "$v mmol/L ${trend.arrow}"
        }

        val status: String? = when (state) {
            is BleState.Ready -> null
            is BleState.WaitingForSensor -> "Sensor out of reach — reconnecting"
            is BleState.BluetoothOff -> "Bluetooth is off"
            is BleState.SessionEnded -> "Sensor session ended — insert a new sensor"
            is BleState.Connecting, is BleState.DiscoveringServices, is BleState.Connected -> "Connecting…"
            is BleState.Disconnected -> "Monitoring stopped"
            is BleState.Error -> "Error: ${state.message}"
        }

        val ageText = ageMs?.let {
            val min = it / 60_000
            if (min < 1) "just now" else "$min min ago"
        }

        val title = value ?: (status ?: "Waiting for first reading")
        val text = listOfNotNull(
            if (value != null) status else null,
            if (value != null && stale) "last reading $ageText" else null,
        ).joinToString(" · ").ifEmpty { if (value != null) "Linx sensor" else "" }

        return NotificationContent(title, text, latest?.epochMillis, stale || state !is BleState.Ready)
    }
}
