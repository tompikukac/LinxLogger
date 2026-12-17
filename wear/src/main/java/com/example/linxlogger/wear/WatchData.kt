package com.example.linxlogger.wear

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The last message from the phone (WatchSync): finished glucose text + reading time, and the numbers for the gauges
 * as shown on the phone (null = not available). Pure, unit-tested.
 */
data class WatchData(
    val text: String?,
    val timeMillis: Long,
    val mmol: Double? = null,
    val delta: Double? = null,
    val tirPercent: Int? = null,
    val avgMmol: Double? = null,
    /** The phone's monitoring state ([WatchStatus]) and its time (warm-up: first reading due; ended: end). */
    val status: Int = WatchStatus.OK,
    val statusAtMillis: Long? = null,
) {
    /** A real reading (not "--" / nothing received). */
    val hasReading: Boolean get() = !text.isNullOrEmpty() && text != NO_DATA && timeMillis > 0

    /** Everything counts as current until the reading is 15 min old, then "--". */
    val validUntilMillis: Long get() = timeMillis + VALID_MS

    fun isFresh(nowMillis: Long) = hasReading && nowMillis < validUntilMillis

    /**
     * This message on top of the stored one: a message without a reading (new sensor warming up / not started) keeps
     * the last reading and its numbers and only takes the status — the face never goes back to "no data" once it has
     * shown a value (the Galaxy runtime stopped drawing slots that did, 2026-12-17); the status picture covers it.
     */
    fun over(stored: WatchData): WatchData =
        if (hasReading || !stored.hasReading) this else stored.copy(status = status, statusAtMillis = statusAtMillis)

    companion object {
        const val NO_DATA = "--"
        const val VALID_MS = 15 * 60_000L

        /** "+0.4", "−0.6" (typographic minus, like the phone's 15-min change). */
        fun deltaText(delta: Double): String {
            val t = (delta * 10).roundToInt()
            val s = String.format(Locale.US, "%.1f", abs(t) / 10.0)
            return if (t < 0) "−$s" else "+$s"
        }

        fun oneDecimal(v: Double): String = String.format(Locale.US, "%.1f", v)
    }
}

/** A gauge: scale and colours along it (one colour per equal step, not interpolated). */
data class Gauge(val min: Float, val max: Float, val colours: IntArray) {
    fun clamp(v: Double): Float = v.toFloat().coerceIn(min, max)

    companion object {
        // Phone colours (ui/theme/Color.kt): chart line Line*, change bar Change*, averages bar.
        private const val BLUE = 0xFF9EB8E8.toInt()
        private const val TURQUOISE = 0xFF94D3CC.toInt()
        private const val GREEN = 0xFF7DBF7A.toInt()
        private const val YELLOW = 0xFFE8D58C.toInt()
        private const val RED = 0xFFE89A9A.toInt()
        private const val ALARM = 0xFFFF4D55.toInt()
        private const val ORANGE = 0xFFFF8A5C.toInt()
        private const val VERY_FAST = 0xFFF0646C.toInt()
        private const val GREY = 0xFF5A5560.toInt()

        /** Glucose 2–15 mmol/L in 1-mmol steps: < 3 blue · 3–4 turquoise · 4–8 green · 8–10 yellow · 10–13 red · > 13 alarming red. */
        val GLUCOSE = Gauge(2f, 15f, intArrayOf(BLUE, TURQUOISE, GREEN, GREEN, GREEN, GREEN, YELLOW, YELLOW, RED, RED, RED, ALARM, ALARM))

        /** 15-min change −3…+3 in 0.5 steps, 0 in the middle: stable ±0.5 · changing · fast · very fast (DeltaBand, approx.). */
        val CHANGE = Gauge(-3f, 3f, intArrayOf(
            VERY_FAST, VERY_FAST, VERY_FAST, ORANGE, YELLOW, GREEN,   // −3 … 0
            GREEN, YELLOW, YELLOW, ORANGE, ORANGE, VERY_FAST))       // 0 … +3

        /** Time in 3.9–10.0, 0–100 % in 10 % steps: < 50 red · 50–70 yellow · ≥ 70 green (goal > 70 %). */
        val TIR = Gauge(0f, 100f, intArrayOf(RED, RED, RED, RED, RED, YELLOW, YELLOW, GREEN, GREEN, GREEN))

        /** 24 h average 3–10 mmol/L in 1-mmol steps, like the phone's averages bar: green 5–6, yellow 6–9 (target ≤ 8.6), else grey. */
        val AVERAGE = Gauge(3f, 10f, intArrayOf(GREY, GREY, GREEN, YELLOW, YELLOW, YELLOW, GREY))
    }
}
