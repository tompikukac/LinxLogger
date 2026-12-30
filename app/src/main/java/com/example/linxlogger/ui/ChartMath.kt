package com.example.linxlogger.ui

import java.util.TimeZone
import kotlin.math.abs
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
     * The chart's data: [older] readings (14 days, all sensors) before the first of [recent] (this session's last 24 h),
     * then [recent]. Both (epoch ms, mmol/L), oldest first.
     */
    fun merge(recent: List<Pair<Long, Double>>, older: List<Pair<Long, Double>>): List<Pair<Long, Double>> {
        val first = recent.firstOrNull()?.first ?: Long.MAX_VALUE
        return older.filter { it.first < first } + recent
    }

    /** As above with the [archive] (beyond the 14 days) in front: only its points before the first of the others. */
    fun merge(recent: List<Pair<Long, Double>>, older: List<Pair<Long, Double>>, archive: ChartArchive?): List<Pair<Long, Double>> {
        val newer = merge(recent, older)
        if (archive == null) return newer
        val first = newer.firstOrNull()?.first ?: Long.MAX_VALUE
        return archive.points.filter { it.first < first } + newer
    }

    /** Lowest, average and highest reading in a chart window, and how many readings it holds. */
    data class WindowStats(val min: Double, val avg: Double, val max: Double, val count: Int)

    /** Stats of the readings inside [startMs]..[endMs] (raw readings, not the chart's averaged buckets); null if none. */
    fun windowStats(points: List<Pair<Long, Double>>, startMs: Long, endMs: Long): WindowStats? {
        var min = Double.MAX_VALUE; var max = -Double.MAX_VALUE; var sum = 0.0; var n = 0
        for ((t, v) in points) {
            if (t < startMs || t > endMs) continue
            if (v < min) min = v
            if (v > max) max = v
            sum += v; n++
        }
        return if (n == 0) null else WindowStats(min, sum / n, max, n)
    }

    /**
     * As above, plus the [archive] buckets in the window that lie before the first of [points] (each counts with its
     * own lowest, highest and number of readings, so the stats stay those of the raw readings).
     */
    fun windowStats(points: List<Pair<Long, Double>>, startMs: Long, endMs: Long, archive: ChartArchive?): WindowStats? {
        val raw = windowStats(points, startMs, endMs)
        if (archive == null) return raw
        val first = points.firstOrNull()?.first ?: Long.MAX_VALUE
        var min = raw?.min ?: Double.MAX_VALUE; var max = raw?.max ?: -Double.MAX_VALUE
        var sum = (raw?.avg ?: 0.0) * (raw?.count ?: 0); var n = raw?.count ?: 0
        for (b in archive.buckets) {
            if (b.t < startMs || b.t > endMs || b.t >= first) continue
            if (b.min < min) min = b.min
            if (b.max > max) max = b.max
            sum += b.avg * b.n; n += b.n
        }
        return if (n == 0) null else WindowStats(min, sum / n, max, n)
    }

    /**
     * What a chart window covers, for the line under Min · Avg · Max: "Last 24 h" (a range button),
     * "09:50 – now", "09:50 – 14:50", "16 Dec 22:10 – 17 Dec 04:10", "3 Dec – 10 Dec" (over a day).
     */
    fun windowLabel(startMs: Long, endMs: Long, live: Boolean, presetHours: Int?, tz: TimeZone, locale: java.util.Locale): String {
        if (live && presetHours != null) return "Last ${ChartViewport.presetLabel(presetHours)}"
        fun fmt(p: String) = java.text.SimpleDateFormat(p, locale).apply { timeZone = tz }
        val time = fmt("HH:mm"); val day = fmt("d MMM"); val dayKey = fmt("yyyyMMdd")
        val multiDay = endMs - startMs > 24 * ChartViewport.HOUR_MS
        val from = if (multiDay) day.format(startMs)
            else if (dayKey.format(startMs) != dayKey.format(endMs)) "${day.format(startMs)} ${time.format(startMs)}"
            else time.format(startMs)
        val to = when {
            live -> "now"
            multiDay -> day.format(endMs)
            dayKey.format(startMs) != dayKey.format(endMs) -> "${day.format(endMs)} ${time.format(endMs)}"
            else -> time.format(endMs)
        }
        return "$from – $to"
    }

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

    /** Local midnights strictly inside the window (DST-safe) — where the chart's day tags go. */
    fun midnights(startMs: Long, endMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Long> =
        timeTicksMinutes(startMs, endMs, 24 * 60, zone).filter { it in (startMs + 1) until endMs }

    private fun ceilDiv(a: Long, b: Long): Long = -Math.floorDiv(-a, b)

    /**
     * The point closest in time to [t] (input oldest first), or null if none is within [maxDistMs]
     * (e.g. a tap into a gap). Ties go to the older point.
     */
    fun nearest(points: List<Pair<Long, Double>>, t: Long, maxDistMs: Long): Pair<Long, Double>? {
        if (points.isEmpty()) return null
        var lo = 0; var hi = points.size - 1
        while (lo < hi) { val mid = (lo + hi) / 2; if (points[mid].first < t) lo = mid + 1 else hi = mid }
        val best = listOfNotNull(points.getOrNull(lo - 1), points[lo]).minByOrNull { abs(it.first - t) }!!
        return best.takeIf { abs(it.first - t) <= maxDistMs }
    }

    /**
     * Averages points per [bucketMs] (time = bucket's mean time), so a 14-day chart draws ~4 000
     * points instead of 20 000. Gaps stay gaps: empty buckets produce nothing. Input oldest first.
     */
    fun downsample(points: List<Pair<Long, Double>>, bucketMs: Long): List<Pair<Long, Double>> {
        if (bucketMs <= 1 || points.isEmpty()) return points
        val out = ArrayList<Pair<Long, Double>>(points.size / 4 + 1)
        var bucket = Math.floorDiv(points[0].first, bucketMs)
        var sumT = 0.0; var sumV = 0.0; var n = 0
        for ((t, v) in points) {
            val b = Math.floorDiv(t, bucketMs)
            if (b != bucket && n > 0) {
                out += (sumT / n).toLong() to sumV / n
                sumT = 0.0; sumV = 0.0; n = 0
            }
            bucket = b; sumT += t; sumV += v; n++
        }
        if (n > 0) out += (sumT / n).toLong() to sumV / n
        return out
    }

    /** Bucket for [downsample]: 5 min for a week or more, 2 min above a day, none below. */
    fun downsampleBucketMs(spanMs: Long): Long = when {
        spanMs >= 7 * 24 * 3_600_000L -> 5 * 60_000L
        spanMs > 24 * 3_600_000L -> 2 * 60_000L
        else -> 0L
    }
}
