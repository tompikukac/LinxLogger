package com.example.linxlogger.ble

import kotlin.math.abs

/**
 * Trend derived from recent readings. The Linx CGM's RACP records carry no
 * trend field, so we compute one: least-squares slope over the last
 * [WINDOW_MIN] minutes, in mmol/L per minute.
 */
enum class Trend(val arrow: String) {
    RISING_FAST("⇈"), RISING("↑"), RISING_SLOW("↗"),
    STEADY("→"),
    FALLING_SLOW("↘"), FALLING("↓"), FALLING_FAST("⇊"),
    UNKNOWN("?");

    companion object {
        const val WINDOW_MIN = 15
        private const val MIN_POINTS = 5

        /** [readings] as (time offset in minutes, mmol/L), any order. */
        fun from(readings: List<Pair<Int, Double>>): Trend {
            if (readings.isEmpty()) return UNKNOWN
            val latest = readings.maxOf { it.first }
            val pts = readings.filter { it.first > latest - WINDOW_MIN }
            if (pts.size < MIN_POINTS) return UNKNOWN
            val slope = slope(pts)
            val a = abs(slope)
            // Thresholds ≈ 1 / 2 / 3 mg/dL per minute
            val t = when {
                a < 0.056 -> return STEADY
                a < 0.11 -> 1
                a < 0.17 -> 2
                else -> 3
            }
            return if (slope > 0) listOf(RISING_SLOW, RISING, RISING_FAST)[t - 1]
            else listOf(FALLING_SLOW, FALLING, FALLING_FAST)[t - 1]
        }

        fun slope(pts: List<Pair<Int, Double>>): Double {
            val n = pts.size
            val mx = pts.sumOf { it.first.toDouble() } / n
            val my = pts.sumOf { it.second } / n
            val num = pts.sumOf { (it.first - mx) * (it.second - my) }
            val den = pts.sumOf { (it.first - mx) * (it.first - mx) }
            return if (den == 0.0) 0.0 else num / den
        }
    }
}
