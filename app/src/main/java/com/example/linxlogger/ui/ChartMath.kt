package com.example.linxlogger.ui

import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.floor

/** Pure helpers for the glucose chart (unit-tested). Values in mmol/L, times in epoch millis. */
object ChartMath {

    /** Target range shaded on the chart (international consensus "time in range"). */
    const val TARGET_LOW = 3.9
    const val TARGET_HIGH = 10.0
    /** Upper end of the tight range (3.9–7.8), shaded stronger. */
    const val TIGHT_HIGH = 7.8

    /** Consecutive readings further apart than this are not joined by a line. */
    const val MAX_JOIN_GAP_MS = 150_000L

    /**
     * Y axis range: always shows at least 3–12 mmol/L (so the target band is visible and
     * the scale doesn't jump around), widened to whole numbers to fit lower/higher values.
     */
    fun yRange(values: List<Double>): Pair<Double, Double> {
        val lo = minOf(3.0, floor(values.minOrNull() ?: 3.0))
        val hi = maxOf(12.0, ceil(values.maxOrNull() ?: 12.0))
        return lo to hi
    }

    /** Horizontal grid lines: every 2 mmol/L, on even numbers inside the range. */
    fun yTicks(lo: Double, hi: Double): List<Int> =
        (ceil(lo).toInt()..floor(hi).toInt()).filter { it % 2 == 0 }

    /** Points split into runs wherever a gap is longer than [maxGapMs]. Input must be time-ordered. */
    fun segments(points: List<Pair<Long, Double>>, maxGapMs: Long = MAX_JOIN_GAP_MS): List<List<Pair<Long, Double>>> {
        val out = mutableListOf<MutableList<Pair<Long, Double>>>()
        for (p in points) {
            val run = out.lastOrNull()
            if (run == null || p.first - run.last().first > maxGapMs) out += mutableListOf(p) else run += p
        }
        return out
    }

    /**
     * Raw values where [GlucoseRange] changes (it classifies the value rounded to one decimal,
     * so "< 3.0 shown" means < 2.95 raw, etc.). Index i separates band i from band i + 1.
     */
    private val RANGE_THRESHOLDS = doubleArrayOf(2.95, 3.85, 7.85, 10.05, 13.05)

    /**
     * Splits one gap-free run of points into pieces of a single [GlucoseRange] each. Where the
     * line crosses a band boundary, an interpolated point exactly on the boundary ends one piece
     * and starts the next, so the colour changes at the boundary, not at the next reading.
     */
    fun rangeRuns(segment: List<Pair<Long, Double>>): List<Pair<GlucoseRange, List<Pair<Long, Double>>>> {
        if (segment.isEmpty()) return emptyList()
        val runs = mutableListOf<Pair<GlucoseRange, List<Pair<Long, Double>>>>()
        var band = GlucoseRange.of(segment[0].second)
        var current = mutableListOf(segment[0])
        for (k in 1 until segment.size) {
            val a = segment[k - 1]
            val b = segment[k]
            val target = GlucoseRange.of(b.second)
            while (band != target) {
                val up = target.ordinal > band.ordinal
                val threshold = RANGE_THRESHOLDS[if (up) band.ordinal else band.ordinal - 1]
                val f = (threshold - a.second) / (b.second - a.second)
                val crossing = (a.first + ((b.first - a.first) * f).toLong()) to threshold
                current += crossing
                runs += band to current
                band = GlucoseRange.entries[band.ordinal + if (up) 1 else -1]
                current = mutableListOf(crossing)
            }
            current += b
        }
        runs += band to current
        return runs
    }

    /** Time-axis labels on whole local hours that are multiples of [stepHours] (e.g. 00, 03, 06 …). */
    fun timeTicks(startMs: Long, endMs: Long, stepHours: Int, zone: TimeZone = TimeZone.getDefault()): List<Long> =
        timeTicksMinutes(startMs, endMs, stepHours * 60, zone)

    /** Like [timeTicks] with a step in minutes (30 ⇒ 13:00, 13:30 …), aligned in local time. */
    fun timeTicksMinutes(startMs: Long, endMs: Long, stepMinutes: Int, zone: TimeZone = TimeZone.getDefault()): List<Long> {
        val step = stepMinutes * 60_000L
        val ticks = mutableListOf<Long>()
        // Align in local time; recompute the offset per tick so DST changes stay on the hour.
        var localFirst = ceilDiv(startMs + zone.getOffset(startMs), step) * step
        while (true) {
            val t = localFirst - zone.getOffset(localFirst - zone.getOffset(startMs))
            if (t > endMs) break
            if (t >= startMs) ticks += t
            localFirst += step
        }
        return ticks
    }

    private fun ceilDiv(a: Long, b: Long): Long = -Math.floorDiv(-a, b)
}
