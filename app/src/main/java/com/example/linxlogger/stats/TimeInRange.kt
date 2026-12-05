package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.ui.GlucoseRange

/**
 * Share of time in four bands (fractions 0…1, summing to 1), classified on the displayed
 * value like [GlucoseRange]: low < 3.9 · mid 3.9–7.8 · mid-high 7.8–10.0 · high > 10.0.
 * mid alone = "time in tight range" (typical without diabetes ≥ 90 %);
 * mid + mid-high = "time in range" 3.9–10.0 (target with diabetes > 70 %).
 */
data class TimeInRange(val low: Double, val mid: Double, val midHigh: Double, val high: Double) {
    val inRange: Double get() = mid + midHigh

    companion object {
        /** null when the window has less than [Averages.MIN_COVERAGE] usable readings. Severe readings are left out. */
        fun of(points: List<RawPoint>, windowMs: Long): TimeInRange? {
            val usable = points.filterNot { it.isSevere }
            if (usable.isEmpty() || usable.size.toDouble() / (windowMs / 60_000L) < Averages.MIN_COVERAGE) return null
            var low = 0; var mid = 0; var midHigh = 0; var high = 0
            for (p in usable) when (GlucoseRange.of(p.mgdl / MGDL_PER_MMOL)) {
                GlucoseRange.VERY_LOW, GlucoseRange.LOW -> low++
                GlucoseRange.IN_RANGE -> mid++
                GlucoseRange.UPPER -> midHigh++
                GlucoseRange.HIGH, GlucoseRange.VERY_HIGH -> high++
            }
            val n = usable.size.toDouble()
            return TimeInRange(low / n, mid / n, midHigh / n, high / n)
        }
    }
}

/** Layout of the vertical bar (pure, unit-tested): segment heights and label positions. */
object TirLayout {
    /**
     * Segment heights for [fractions] (top to bottom) in a bar of [total] height; segments with
     * time > 0 get at least [minSegment] so a tiny band stays visible; empty ones get 0.
     */
    fun segments(fractions: List<Double>, total: Float, minSegment: Float): List<Float> {
        val raw = fractions.map { if (it <= 0.0) 0f else maxOf(minSegment, (it * total).toFloat()) }
        val sum = raw.sum()
        return if (sum == 0f) raw else raw.map { it * total / sum }
    }

    /**
     * Label centres as close as possible to [wanted] (the segment middles), at least [gap] apart
     * and inside [0, total] — tiny neighbouring segments push their labels apart just enough.
     */
    fun spread(wanted: List<Float>, gap: Float, total: Float): List<Float> {
        if (wanted.isEmpty()) return wanted
        val y = wanted.toMutableList()
        val lo = gap / 2; val hi = total - gap / 2
        repeat(50) {
            for (i in 1 until y.size) y[i] = maxOf(y[i], y[i - 1] + gap)
            y[y.lastIndex] = minOf(y.last(), hi)
            for (i in y.lastIndex - 1 downTo 0) y[i] = minOf(y[i], y[i + 1] - gap)
            y[0] = maxOf(y[0], lo)
        }
        return y
    }
}
