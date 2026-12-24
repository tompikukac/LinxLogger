package com.example.linxlogger.ui

/**
 * Visible time window of the glucose chart (pure, unit-tested).
 * [endMs] null = "live": the window ends at now and follows new readings.
 */
data class ChartViewport(val spanMs: Long, val endMs: Long? = null) {
    val isLive: Boolean get() = endMs == null
    fun end(nowMs: Long): Long = endMs ?: nowMs
    fun start(nowMs: Long): Long = end(nowMs) - spanMs
    /**
     * Room drawn right of [end] for the glucose forecast (design B, 2026-12-24): a fifth of the span,
     * at most 30 min. Always there (live or not), so the chart doesn't jump when the forecast comes
     * and goes; scrolled back, it shows the readings after [end].
     */
    val aheadMs: Long get() = minOf(spanMs / 5, 30 * 60_000L)

    companion object {
        const val HOUR_MS = 3_600_000L
        const val MIN_SPAN_MS = HOUR_MS
        /** The chart reaches back 14 days (the raw readings kept on the phone) — the window never leaves it. */
        const val MAX_SPAN_MS = 14 * 24 * HOUR_MS
        /** Closer to now than this ⇒ back to live. */
        const val LIVE_SNAP_MS = 60_000L
        /** Range buttons (2026-12-06; 7 d and 14 d added the same day, M15 item 15 option A). */
        val PRESET_HOURS = listOf(2, 8, 24, 7 * 24, 14 * 24)

        /** "2 h", "24 h", "7 d". */
        fun presetLabel(hours: Int) = if (hours >= 48) "${hours / 24} d" else "$hours h"

        fun preset(hours: Int) = ChartViewport(hours * HOUR_MS)

        /** Keeps the window inside [now − 14 d, now] with a span of 1 h – 14 d; snaps to live near now. */
        fun clamp(spanMs: Long, endMs: Long, nowMs: Long): ChartViewport {
            val span = spanMs.coerceIn(MIN_SPAN_MS, MAX_SPAN_MS)
            val end = endMs.coerceAtMost(nowMs).coerceAtLeast(nowMs - MAX_SPAN_MS + span)
            return if (end >= nowMs - LIVE_SNAP_MS) ChartViewport(span) else ChartViewport(span, end)
        }

        /**
         * Applies a pinch/drag step. [zoom] > 1 = fingers apart (zoom in) around [focusFrac]
         * (0 = left edge, 1 = right edge); [panFrac] moves the window by a share of its width
         * (negative = back in time). Zooming while live keeps the right edge on now.
         */
        fun transform(vp: ChartViewport, zoom: Double, focusFrac: Double, panFrac: Double, nowMs: Long): ChartViewport {
            val start = vp.start(nowMs)
            val newSpan = (vp.spanMs / zoom).toLong().coerceIn(MIN_SPAN_MS, MAX_SPAN_MS)
            if (vp.isLive && zoom != 1.0) return clamp(newSpan, nowMs, nowMs)
            val focusT = start + focusFrac * vp.spanMs
            val newStart = focusT - focusFrac * newSpan
            val newEnd = newStart + newSpan + panFrac * newSpan
            return clamp(newSpan, newEnd.toLong(), nowMs)
        }

        /** The highlighted range button, or null after zooming / moving by hand. */
        fun activePreset(vp: ChartViewport): Int? =
            PRESET_HOURS.firstOrNull { vp.isLive && vp.spanMs == it * HOUR_MS }

        /** Time-axis step for a window: 30 min up to 3 h, then 1 / 2 / 3 / 6 h, then whole days. */
        fun tickStepMinutes(spanMs: Long): Int = when {
            spanMs <= 3 * HOUR_MS -> 30
            spanMs <= 6 * HOUR_MS -> 60
            spanMs <= 12 * HOUR_MS -> 120
            spanMs <= 24 * HOUR_MS -> 180
            spanMs <= 72 * HOUR_MS -> 360
            else -> 1440
        }

        /** Above a day the line is thinner and readings are averaged per few minutes (see [ChartMath.downsample]). */
        fun isMultiDay(spanMs: Long) = spanMs > 24 * HOUR_MS
    }
}
