package com.example.linxlogger.stats

import kotlin.math.abs
import kotlin.math.roundToInt

/** How fast glucose is changing, from the 15-minute change (colours of the change bar). */
enum class DeltaBand { STABLE, CHANGING, FAST, VERY_FAST;

    companion object {
        /**
         * Limits from the user's panel spec (2026-12-06), on the displayed (1-decimal) change.
         * Falling turns colour sooner than rising:
         * stable −0.5…+0.5 · changing +0.5…+1.5 / −0.5…−1.0 · fast +1.5…+2.5 / −1.0…−1.5 · very fast beyond.
         * The boundary value belongs to the calmer band (+0.5 stable, −1.0 changing, +2.5 fast).
         */
        fun of(delta: Double): DeltaBand {
            val d = (delta * 10).roundToInt()   // tenths, so 0.5 compares exactly
            return when {
                d in -5..5 -> STABLE
                d in 6..15 || d in -10..-6 -> CHANGING
                d in 16..25 || d in -15..-11 -> FAST
                else -> VERY_FAST
            }
        }
    }
}

/** One glucose point for the change calculation. */
data class DeltaPoint(val epochMillis: Long, val mmol: Double, val severe: Boolean)

/** Change of glucose over the last 15 minutes, as shown next to the value. */
object GlucoseDelta {
    const val SPAN_MIN = 15
    /** Accept a reading 13–17 min before the latest one (a missed minute doesn't hide the change). */
    const val TOLERANCE_MIN = 2

    /**
     * Displayed latest value − displayed value ~15 min earlier (so the number matches what the
     * list shows), rounded to 1 decimal. Null without a usable reading 13–17 min earlier, or if
     * either reading is flagged severe. [points] in time order.
     */
    fun of(points: List<DeltaPoint>): Double? {
        val latest = points.lastOrNull() ?: return null
        if (latest.severe) return null
        val target = latest.epochMillis - SPAN_MIN * 60_000L
        val earlier = points
            .filter { abs(it.epochMillis - target) <= TOLERANCE_MIN * 60_000L }
            .minByOrNull { abs(it.epochMillis - target) }
            ?: return null
        if (earlier.severe) return null
        return (tenths(latest.mmol) - tenths(earlier.mmol)) / 10.0
    }

    /** "+1.2", "−0.8", "+0.0" — always signed, typographic minus. */
    fun text(delta: Double): String {
        val t = (delta * 10).roundToInt()
        val s = String.format(java.util.Locale.US, "%.1f", abs(t) / 10.0)
        return if (t < 0) "−$s" else "+$s"
    }

    private fun tenths(mmol: Double) = (mmol * 10).roundToInt()
}
