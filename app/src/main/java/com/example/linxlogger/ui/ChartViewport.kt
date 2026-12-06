package com.example.linxlogger.ui

/**
 * Visible time window of the glucose chart (pure, unit-tested).
 * [endMs] null = "live": the window ends at now and follows new readings.
 */
data class ChartViewport(val spanMs: Long, val endMs: Long? = null) {
    val isLive: Boolean get() = endMs == null
    fun end(nowMs: Long): Long = endMs ?: nowMs
    fun start(nowMs: Long): Long = end(nowMs) - spanMs

    companion object {
        const val HOUR_MS = 3_600_000L
        const val MIN_SPAN_MS = HOUR_MS
        /** The tab holds the last 24 h — the window never leaves it. */
        const val MAX_SPAN_MS = 24 * HOUR_MS
        /** Closer to now than this ⇒ back to live. */
        const val LIVE_SNAP_MS = 60_000L
        /** Range buttons (chosen 2026-12-06). */
        val PRESET_HOURS = listOf(2, 8, 24)

        fun preset(hours: Int) = ChartViewport(hours * HOUR_MS)

        /** Keeps the window inside [now − 24 h, now] with a span of 1–24 h; snaps to live near now. */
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

        /** Time-axis label step for a window: 30 min up to 3 h, then 1 / 2 / 3 h. */
        fun tickStepMinutes(spanMs: Long): Int = when {
            spanMs <= 3 * HOUR_MS -> 30
            spanMs <= 6 * HOUR_MS -> 60
            spanMs <= 12 * HOUR_MS -> 120
            else -> 180
        }
    }
}
