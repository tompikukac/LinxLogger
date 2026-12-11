package com.example.linxlogger.watch

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.stats.GlucoseDelta
import java.util.Locale
import kotlin.math.roundToInt

/**
 * M20a: what the watch complications show — finished text plus the reading's time (the watch lets everything
 * expire 15 min after [timeMillis]), and for the gauges the numbers as displayed on the phone: value (1 decimal),
 * 15-min change (1 decimal), 24 h time in 3.9–10.0 (whole %), 24 h average (1 decimal). null = not available
 * (e.g. < 70 % of the day recorded, no reading 13–17 min earlier). ~50 bytes in one data item.
 */
data class WatchValue(
    val text: String,
    val timeMillis: Long,
    val mmol: Double? = null,
    val delta: Double? = null,
    val tirPercent: Int? = null,
    val avgMmol: Double? = null,
    /**
     * Last 3 h for the watch's sparkline, (epoch ms, mmol) every 5 min, severe left out. Only sent once when the
     * watch (re)connects — after that the watch keeps its own history from the values it receives.
     */
    val history: List<Pair<Long, Double>> = emptyList(),
)

/** Pure rules for the watch value and when to send it (M20a minimal, CLAUDE.md). */
object WatchText {
    /** Shown on the watch when there is nothing current to show. */
    const val NO_DATA = "--"
    /** Steady text is re-sent once its reading is this much newer than the last one sent (watch expiry is 15 min). */
    const val HEARTBEAT_MS = 10 * 60_000L

    /**
     * Value for the watch, or null when there is nothing to send yet (no reading).
     * Disconnect / session ended ⇒ [NO_DATA] at once, so the watch never looks current after monitoring stopped.
     * Severe reading or sensor fault ⇒ the value with "!" (the phone greys it out). Unknown trend ⇒ no arrow.
     */
    fun of(
        state: BleState,
        readings: List<GlucoseReading>,
        sensorFault: Boolean,
        nowMillis: Long,
        averages: GlucoseAverages? = null,
    ): WatchValue? {
        if (state is BleState.Disconnected || state is BleState.SessionEnded) return WatchValue(NO_DATA, nowMillis)
        val latest = readings.lastOrNull() ?: return null
        val severe = sensorFault || latest.record.annunciation.isSevere
        val number = String.format(Locale.US, "%.1f", latest.mmol)
        val text = if (severe) "$number!" else {
            val trend = Trend.from(readings.takeLast(Trend.WINDOW_MIN).map { it.record.timeOffsetMin to it.mmol })
            if (trend == Trend.UNKNOWN) number else number + trend.arrow
        }
        val delta = if (severe) null else
            GlucoseDelta.of(readings.takeLast(30).map { DeltaPoint(it.epochMillis, it.mmol, it.record.annunciation.isSevere) })
        return WatchValue(
            text, latest.epochMillis,
            mmol = tenth(latest.mmol),
            delta = delta?.let(::tenth),
            tirPercent = averages?.timeInRange?.let { (it.inRange * 100).roundToInt() },
            avgMmol = averages?.day?.mmol?.let(::tenth),
            history = history(readings, latest.epochMillis),
        )
    }

    const val HISTORY_MS = 3 * 3_600_000L
    const val HISTORY_STEP_MS = 5 * 60_000L

    /** The last 3 h before [endMillis], newest reading per 5-min step, severe readings left out, 1 decimal. */
    fun history(readings: List<GlucoseReading>, endMillis: Long): List<Pair<Long, Double>> =
        readings.asSequence()
            .filter { it.epochMillis > endMillis - HISTORY_MS && it.epochMillis <= endMillis && !it.record.annunciation.isSevere }
            .groupBy { (endMillis - it.epochMillis) / HISTORY_STEP_MS }
            .map { (_, r) -> r.maxBy { it.epochMillis }.let { it.epochMillis to tenth(it.mmol) } }
            .sortedBy { it.first }

    /**
     * Send when anything shown changes (text, change, TIR, average), or as a heartbeat once the reading is
     * ≥ 10 min newer than the last one sent. "--" is sent once, not repeated.
     */
    fun shouldSend(last: WatchValue?, next: WatchValue): Boolean =
        last == null || next.copy(timeMillis = 0, history = emptyList()) != last.copy(timeMillis = 0, history = emptyList()) ||
            (next.text != NO_DATA && next.timeMillis - last.timeMillis >= HEARTBEAT_MS)

    private fun tenth(v: Double) = (v * 10).roundToInt() / 10.0
}
