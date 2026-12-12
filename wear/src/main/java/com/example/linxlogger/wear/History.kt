package com.example.linxlogger.wear

/**
 * The watch's own 3-hour glucose history for the sparkline (pure, unit-tested): every value it receives is added;
 * the phone fills gaps once per (re)connect. Severe ("6.8!") and "--" are never added.
 */
object History {
    const val SPAN_MS = 3 * 3_600_000L
    /** Readings further apart than this are not joined by a line. */
    const val GAP_MS = 15 * 60_000L

    data class Point(val timeMillis: Long, val mmol: Double)

    /** [old] + [add], one point per time, sorted, only the 3 h before the newest point. */
    fun merge(old: List<Point>, add: List<Point>): List<Point> {
        val all = (old + add).associateBy { it.timeMillis }.values.sortedBy { it.timeMillis }
        val newest = all.lastOrNull()?.timeMillis ?: return emptyList()
        return all.filter { it.timeMillis > newest - SPAN_MS }
    }

    fun encode(points: List<Point>): String = points.joinToString(";") { "${it.timeMillis}:${it.mmol}" }

    fun decode(s: String?): List<Point> = s.orEmpty().split(";").mapNotNull { p ->
        val (t, v) = p.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
        Point(t.toLongOrNull() ?: return@mapNotNull null, v.toDoubleOrNull() ?: return@mapNotNull null)
    }
}

/**
 * Sparkline geometry (pure): the last 3 h ending at [endMillis] in a square of [size] px with [pad] px padding.
 * Y range at least 3–12 mmol/L (like the phone's chart), widened to the data. Each segment coloured by the range
 * of its newer point (the phone's chart line colours). Gaps > 15 min are not joined.
 */
object Sparkline {
    data class Segment(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val colour: Int)
    data class Layout(val segments: List<Segment>, val dots: List<Pair<Float, Float>>, val yOf: (Double) -> Float, val lastColour: Int?)

    /** Square picture of [size] px with [pad] on every side (the small round slots). */
    fun layout(points: List<History.Point>, endMillis: Long, size: Int, pad: Float): Layout =
        layout(points, endMillis, pad, pad, size - pad, size - pad)

    /**
     * The last 3 h ending at [endMillis] drawn into the box [left]…[right] × [top]…[bottom] (newest at [right]).
     * y range at least 3–12 mmol/L, widened by 0.5 beyond the lowest/highest point shown.
     */
    fun layout(points: List<History.Point>, endMillis: Long, left: Float, top: Float, right: Float, bottom: Float): Layout {
        val shown = points.filter { it.timeMillis > endMillis - History.SPAN_MS && it.timeMillis <= endMillis }
        val lo = minOf(3.0, (shown.minOfOrNull { it.mmol } ?: 3.0) - 0.5)
        val hi = maxOf(12.0, (shown.maxOfOrNull { it.mmol } ?: 12.0) + 0.5)
        val x = { t: Long -> left + (right - left) * (1f - (endMillis - t).toFloat() / History.SPAN_MS) }
        val y = { v: Double -> (top + (bottom - top) * (1 - (v - lo) / (hi - lo))).toFloat() }
        val segments = shown.zipWithNext().filter { (a, b) -> b.timeMillis - a.timeMillis <= GAP }
            .map { (a, b) -> Segment(x(a.timeMillis), y(a.mmol), x(b.timeMillis), y(b.mmol), colourOf(b.mmol)) }
        // a point with no neighbour within 15 min would be invisible as a line: draw it as a dot
        val dots = shown.filterIndexed { i, p ->
            val prev = shown.getOrNull(i - 1); val next = shown.getOrNull(i + 1)
            (prev == null || p.timeMillis - prev.timeMillis > GAP) && (next == null || next.timeMillis - p.timeMillis > GAP)
        }.map { x(it.timeMillis) to y(it.mmol) }
        return Layout(segments, dots, y, shown.lastOrNull()?.let { colourOf(it.mmol) })
    }

    private const val GAP = History.GAP_MS

    /** The phone's chart line colours on the displayed value (ChartMath thresholds 2.95/3.85/7.85/10.05/13.05). */
    fun colourOf(mmol: Double): Int = when {
        mmol < 2.95 -> 0xFF9EB8E8.toInt()
        mmol < 3.85 -> 0xFF94D3CC.toInt()
        mmol < 7.85 -> 0xFF7DBF7A.toInt()
        mmol < 10.05 -> 0xFFE8D58C.toInt()
        mmol < 13.05 -> 0xFFE89A9A.toInt()
        else -> 0xFFFF4D55.toInt()
    }
}

/** The round watch face (450-px face coordinates): where the visible screen ends at a given height. */
object RoundFace {
    const val SIZE = 450f

    /** Left and right screen edge at face height [y], each moved [margin] px inwards (never past the centre). */
    fun edges(y: Float, margin: Float): Pair<Float, Float> {
        val r = SIZE / 2
        val dy = (y - r).coerceIn(-r, r)
        val half = kotlin.math.sqrt(r * r - dy * dy)
        return (r - half + margin).coerceAtMost(r) to (r + half - margin).coerceAtLeast(r)
    }
}
