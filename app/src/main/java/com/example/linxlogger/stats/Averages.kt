package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * A mean over a time window; [mmol] is null when the window isn't covered well enough.
 * [sdMmol] (population SD) and [cv] (%) over the same readings, null when [mmol] is (2026-12-07).
 */
data class AverageStat(val mmol: Double?, val coverage: Double, val sdMmol: Double? = null, val cv: Double? = null)

/** The two averages and the time-in-range split on the Glucose tab (null = not computed yet / not enough data). */
data class GlucoseAverages(
    val day: AverageStat? = null,
    val night: AverageStat? = null,
    val timeInRange: TimeInRange? = null,
    /** False until the first computation has finished. */
    val computed: Boolean = false,
)

/**
 * 24 h average and overnight average (03:00–07:00, a stand-in for fasting glucose).
 * Pure, unit-tested. Readings flagged severe are left out; one reading per minute is
 * expected, so coverage = usable readings / minutes in the window.
 */
object Averages {
    const val MIN_COVERAGE = 0.7
    const val DAY_MS = 24 * 3_600_000L
    val NIGHT_START: LocalTime = LocalTime.of(3, 0)
    val NIGHT_END: LocalTime = LocalTime.of(7, 0)

    /** Typical values without diabetes (shaded on the bars). */
    val DAY_TYPICAL = 5.0..5.8
    val NIGHT_TYPICAL = 3.9..5.5

    /**
     * Targets with diabetes (drawn yellow behind the green typical range): 24 h mean up to 8.6
     * (= GMI 7 %, i.e. mean 154 mg/dL — the usual HbA1c target); overnight/fasting 4.4–7.2
     * (ADA pre-meal target 80–130 mg/dL).
     */
    val DAY_DIABETES_TARGET = 5.0..8.6
    val NIGHT_DIABETES_TARGET = 4.4..7.2

    /** Ends of the bar scale (mmol/L). */
    const val SCALE_MIN = 3.0
    const val SCALE_MAX = 10.0

    fun average(points: List<RawPoint>, windowMs: Long): AverageStat {
        val usable = points.filterNot { it.isSevere }
        val coverage = (usable.size.toDouble() / (windowMs / 60_000L)).coerceAtMost(1.0)
        if (usable.isEmpty() || coverage < MIN_COVERAGE) return AverageStat(null, coverage)
        val m = Moments.of(usable.map { it.mgdl })
        return AverageStat(m.meanMgdl / MGDL_PER_MMOL, coverage, m.sdMgdl / MGDL_PER_MMOL, m.cv)
    }

    /**
     * The most recent **completed** night window [start, end): today's 03:00–07:00 once it's
     * past 07:00 local time, otherwise yesterday's. Local wall-clock times (DST-safe).
     */
    fun nightWindow(nowMillis: Long, zone: ZoneId): Pair<Long, Long> {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val today = now.toLocalDate()
        val endToday = today.atTime(NIGHT_END).atZone(zone)
        val day = if (!now.isBefore(endToday)) today else today.minusDays(1)
        return day.atTime(NIGHT_START).atZone(zone).toInstant().toEpochMilli() to
            day.atTime(NIGHT_END).atZone(zone).toInstant().toEpochMilli()
    }

    /** Position of [mmol] on the bar, 0 … 1 (clamped). */
    fun scalePosition(mmol: Double): Float =
        ((mmol - SCALE_MIN) / (SCALE_MAX - SCALE_MIN)).coerceIn(0.0, 1.0).toFloat()
}
