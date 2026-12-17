package com.example.linxlogger.watch

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.SessionInfo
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
    /** Why there may be no new reading ([WatchStatus]); the watch shows it once the value gets old. */
    val status: Int = WatchStatus.OK,
    /** Warm-up: when the first reading is due; session ended: when it ended. */
    val statusAtMillis: Long? = null,
)

/**
 * The phone's monitoring state for the watch (2026-12-17, watch face S1–S6): the watch keeps showing the last value
 * and, once it is old, says why. Codes are sent as ints — keep in step with the watch app's WatchStatus.
 */
object WatchStatus {
    const val OK = 0
    const val SENSOR_LOST = 1    // waiting for the Linx app's link (sensor out of reach / Linx app not connected)
    const val BT_OFF = 2
    const val STOPPED = 3        // monitoring stopped on the phone
    const val ERROR = 4
    const val ENDED = 5
    const val WARMING_UP = 6
    const val NOT_STARTED = 7

    /** Code + time (warm-up: first reading due; ended: end time). Connecting/joining counts as OK (seconds). */
    fun of(state: BleState, session: SessionInfo?, lastReadingMillis: Long?, nowMillis: Long): Pair<Int, Long?> = when {
        state is BleState.SessionEnded -> ENDED to state.endedAtMillis
        state is BleState.SensorNotStarted -> NOT_STARTED to null
        SensorPhase.isWarmingUp(state, session, lastReadingMillis, nowMillis) ->
            WARMING_UP to session!!.start.epochMillis + SensorPhase.WARM_UP_MS
        state is BleState.WaitingForSensor -> SENSOR_LOST to null
        state is BleState.BluetoothOff -> BT_OFF to null
        state is BleState.Disconnected -> STOPPED to null
        state is BleState.Error -> ERROR to null
        else -> OK to null
    }
}

/** Pure rules for the watch value and when to send it (M20a minimal, CLAUDE.md). */
object WatchText {
    /** Shown on the watch when there is nothing current to show. */
    const val NO_DATA = "--"
    /**
     * Every new reading is sent (they come once a minute): the watch shows a value as old from 5 min (2026-12-17), so a
     * steady value must not wait for a heartbeat. Was 10 min before.
     */
    const val HEARTBEAT_MS = 30_000L

    /**
     * Value for the watch, or null when there is nothing to send yet (no reading, nothing to explain).
     * The last value is always kept, with [WatchStatus] saying why no new one may come (monitoring stopped, session
     * ended, sensor lost, warm-up…); the watch greys it and shows its age and the reason (2026-12-17). No reading but
     * a status worth showing (e.g. a new sensor warming up) ⇒ [NO_DATA] with time 0 and the status.
     * Severe reading or sensor fault ⇒ the value with "!" (the phone greys it out). Unknown trend ⇒ no arrow.
     */
    fun of(
        state: BleState,
        readings: List<GlucoseReading>,
        sensorFault: Boolean,
        nowMillis: Long,
        averages: GlucoseAverages? = null,
        session: SessionInfo? = null,
    ): WatchValue? {
        val latest = readings.lastOrNull()
        val (status, statusAt) = WatchStatus.of(state, session, latest?.epochMillis, nowMillis)
        if (latest == null) return if (status == WatchStatus.OK) null else WatchValue(NO_DATA, 0, status = status, statusAtMillis = statusAt)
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
            status = status, statusAtMillis = statusAt,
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
     * Send when anything shown changes (text, change, TIR, average, status), or when there is a newer reading
     * ([HEARTBEAT_MS] — in practice every reading). "--" is sent once, not repeated.
     */
    fun shouldSend(last: WatchValue?, next: WatchValue): Boolean =
        last == null || next.copy(timeMillis = 0, history = emptyList()) != last.copy(timeMillis = 0, history = emptyList()) ||
            (next.text != NO_DATA && next.timeMillis - last.timeMillis >= HEARTBEAT_MS)

    private fun tenth(v: Double) = (v * 10).roundToInt() / 10.0
}
