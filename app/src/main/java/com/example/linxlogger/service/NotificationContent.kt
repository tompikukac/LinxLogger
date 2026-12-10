package com.example.linxlogger.service

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseDelta
import com.example.linxlogger.ui.GlucoseRange
import java.util.Locale

/** What the ongoing notification shows. Pure, so it can be unit-tested. */
data class NotificationContent(
    /** Plain-text title (accessibility, Wear OS, fallback): e.g. "5.6 mmol/L →". */
    val title: String,
    val text: String,
    /** Time shown by the notification ("5m" etc.); the latest reading's time if any. */
    val whenMillis: Long?,
    /** Data is old or the link is down — rendered as a warning. */
    val stale: Boolean,
    /** Large value for the custom layout, e.g. "5.6 →" (no arrow when stale); null = no reading. */
    val bigValue: String? = null,
    /**
     * Colour, same rules as the app's measurement card: the range of a current, reliable
     * reading; [grey] when it is > 5 min old or the sensor reports a fault; neither = no reading (burgundy).
     */
    val range: GlucoseRange? = null,
    val grey: Boolean = false,
    /**
     * 15-minute change (version B, 2026-12-06: number + colour bar at the right edge). Only with a
     * current, reliable reading and no status text, so the row never gets crowded; null = hidden.
     */
    val delta: Double? = null,
    /** Expanded view: last 3 h as (epoch ms, mmol), severe readings left out. */
    val chart: List<Pair<Long, Double>> = emptyList(),
    /** Right end of the chart: now, rounded down to the minute (so the picture changes at most once a minute). */
    val chartEndMillis: Long = 0,
)

object NotificationContentBuilder {

    /** Readings older than this are called out as stale. */
    const val STALE_AFTER_MS = 5 * 60_000L
    /** Hours in the expanded view's chart. */
    const val CHART_HOURS = 3

    fun build(
        state: BleState,
        readings: List<GlucoseReading>,
        nowMillis: Long,
        /** The sensor's current status reports a severe fault. */
        sensorFault: Boolean = false,
        /** Current session (for the warm-up text); null if unknown. */
        session: SessionInfo? = null,
    ): NotificationContent {
        val latest = readings.lastOrNull()
        val ageMs = latest?.let { nowMillis - it.epochMillis }
        val stale = ageMs == null || ageMs > STALE_AFTER_MS

        val trend = Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
        val number = latest?.let { String.format(Locale.US, "%.1f", it.mmol) }
        val bigValue = number?.let { if (stale) it else "$it ${trend.arrow}" }
        val value = number?.let { if (stale) "$it mmol/L" else "$it mmol/L ${trend.arrow}" }

        val warmingUp = SensorPhase.isWarmingUp(state, session, latest?.epochMillis, nowMillis)
        val status: String? = when (state) {
            is BleState.Ready -> if (warmingUp && session != null) SensorPhase.warmUpText(session.start.epochMillis, nowMillis) else null
            is BleState.SensorNotStarted -> SensorPhase.NOT_STARTED_TEXT
            is BleState.WaitingForSensor -> "Waiting for the Linx app to reconnect"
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
        ).joinToString(" · ")

        val grey = latest != null && (stale || sensorFault || latest.record.annunciation.isSevere)
        val range = if (latest != null && !grey) GlucoseRange.of(latest.mmol) else null
        val delta = if (latest != null && !grey && text.isEmpty()) {
            GlucoseDelta.of(readings.takeLast(30).map { DeltaPoint(it.epochMillis, it.mmol, it.record.annunciation.isSevere) })
        } else null
        val chartEnd = nowMillis / 60_000L * 60_000L
        val chartStart = chartEnd - CHART_HOURS * 3_600_000L
        val chart = readings.filter { it.epochMillis >= chartStart && !it.record.annunciation.isSevere }
            .map { it.epochMillis to it.mmol }
        return NotificationContent(
            title, text, latest?.epochMillis, stale || state !is BleState.Ready || warmingUp, bigValue, range, grey, delta,
            chart = chart,
            chartEndMillis = chartEnd,
        )
    }
}
