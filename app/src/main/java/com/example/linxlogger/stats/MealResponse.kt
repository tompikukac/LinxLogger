package com.example.linxlogger.stats

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * M22 (2026-12-31): how glucose answered one meal — pure, unit-tested; stored per meal in `meals.db` (kept beyond the
 * 90 days of raw readings) and used by the summary. Times are relative to the meal note.
 */
data class MealMetrics(
    val status: Status,
    /** The reading at the meal (closest within ±10 min). */
    val start: Double?,
    /** Highest within 3 h, and how many minutes after the meal. */
    val peak: Double?,
    val peakAfterMin: Int?,
    /** Minutes within 4 h at least 1.0 above the start. */
    val aboveStartMin: Int?,
    /** Minutes until ≤ 10.0 again: 0 = never above, null = not within 5 h (or no data). */
    val backMin: Int?,
    /** Load: area above the start over 4 h, mmol/L × h — height and length in one number. */
    val load: Double?,
    /** Every 5 min from −30 min to +4 h (55 values), mean of the readings within ±2.5 min; null = none. */
    val curve: List<Double?>,
) {
    val rise: Double? get() = if (start != null && peak != null) peak - start else null

    enum class Status(val key: String) {
        /** Usable for the food values. */
        OK("ok"),
        NO_START("no_start"),
        FEW_READINGS("few_readings"),
        /** Another noted meal within 3 h after. */
        ANOTHER_MEAL("another_meal"),
        /** A second rise of ≥ 2.0 after the peak within 3 h — probably an unnoted snack. */
        SECOND_RISE("second_rise"),
        /** The raw readings were gone when the meal was (re)evaluated. */
        NO_DATA("no_data");

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key } ?: NO_DATA
        }
    }
}

object MealResponse {
    const val MINUTE_MS = 60_000L
    const val CURVE_FROM_MIN = -30
    const val CURVE_TO_MIN = 240
    const val CURVE_STEP_MIN = 5
    const val PEAK_MIN = 180
    const val LOAD_MIN = 240
    const val BACK_MIN = 300
    const val START_MIN = 10
    const val ABOVE_START = 1.0
    const val SECOND_RISE = 2.0
    const val COVERAGE = 0.7

    /** The note must be this old before its meal can be evaluated (the 5 h "back in range" window has passed). */
    const val READY_AFTER_MS = (BACK_MIN + 5) * MINUTE_MS

    val CURVE_POINTS: Int get() = (CURVE_TO_MIN - CURVE_FROM_MIN) / CURVE_STEP_MIN + 1

    /**
     * [pts]: readings (time, mmol/L) oldest first, covering −30 min … +5 h around [mealMs]; [otherMeals]: times of other
     * noted meals (only those within 3 h after matter).
     */
    fun analyze(mealMs: Long, pts: List<Pair<Long, Double>>, otherMeals: List<Long> = emptyList()): MealMetrics {
        fun window(fromMin: Int, toMin: Int) = pts.filter { it.first >= mealMs + fromMin * MINUTE_MS && it.first <= mealMs + toMin * MINUTE_MS }
        val curve = (0 until CURVE_POINTS).map { k ->
            val t = mealMs + (CURVE_FROM_MIN + k * CURVE_STEP_MIN) * MINUTE_MS
            val near = pts.filter { abs(it.first - t) <= CURVE_STEP_MIN * MINUTE_MS / 2 }
            if (near.isEmpty()) null else (near.map { it.second }.average() * 10).roundToInt() / 10.0
        }
        val start = window(-START_MIN, START_MIN).minByOrNull { abs(it.first - mealMs) }?.second
            ?: return MealMetrics(MealMetrics.Status.NO_START, null, null, null, null, null, null, curve)
        val load = window(0, LOAD_MIN)
        if (load.size < LOAD_MIN * COVERAGE) return MealMetrics(MealMetrics.Status.FEW_READINGS, start, null, null, null, null, null, curve)
        val peakPts = load.filter { it.first <= mealMs + PEAK_MIN * MINUTE_MS }
        val peak = peakPts.maxBy { it.second }
        val back = if (peak.second <= Summary.HIGH_MMOL) 0 else
            window(((peak.first - mealMs) / MINUTE_MS).toInt(), BACK_MIN).firstOrNull { it.second <= Summary.HIGH_MMOL }
                ?.let { ((it.first - mealMs) / MINUTE_MS).toInt() }
        // Area above the start: each reading stands for one minute.
        val area = load.sumOf { maxOf(0.0, it.second - start) } / 60.0
        val above = load.count { it.second >= start + ABOVE_START }
        // A second rise after the peak (probably an unnoted snack): ≥ 2.0 above the lowest value since the peak.
        var lowest = Double.MAX_VALUE
        var second = false
        for ((t, v) in peakPts) {
            if (t <= peak.first) continue
            lowest = minOf(lowest, v)
            if (v - lowest >= SECOND_RISE) { second = true; break }
        }
        val another = otherMeals.any { it > mealMs && it <= mealMs + PEAK_MIN * MINUTE_MS }
        val status = when {
            another -> MealMetrics.Status.ANOTHER_MEAL
            second -> MealMetrics.Status.SECOND_RISE
            else -> MealMetrics.Status.OK
        }
        return MealMetrics(
            status, start, peak.second, ((peak.first - mealMs) / MINUTE_MS).toInt(), above, back,
            (area * 100).roundToInt() / 100.0, curve,
        )
    }

    /** Curve as stored: "6.1,6.0,,6.3" (empty = no reading). */
    fun curveText(curve: List<Double?>): String = curve.joinToString(",") { it?.toString() ?: "" }

    fun parseCurve(s: String): List<Double?> = if (s.isEmpty()) emptyList() else s.split(',').map { it.toDoubleOrNull() }
}
