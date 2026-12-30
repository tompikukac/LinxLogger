package com.example.linxlogger.ui

/**
 * Readings older than the chart's 14-day history, loaded only for the part of the past the chart shows
 * (2026-12-30, user: scroll back past 14 days). Pure, unit-tested; the query is `SensorController.chartArchive`.
 *
 * The last 14 days stay in memory as before (smooth zoom/pan where the chart is used most). Further back,
 * once the window has settled, the database is asked for that window plus one window's width on each side
 * (so a short pan finds its readings already there), already averaged per [bucketMs] in SQL. Readings older
 * than the raw retention (90 days, M9) only exist as hourly rows: [hourlyUntilMs] says up to where the data is
 * hourly, and the chart then draws it as hourly points.
 */
data class ChartArchive(
    val fromMs: Long,
    val toMs: Long,
    val bucketMs: Long,
    /** Oldest first, one per bucket (or per hourly row). */
    val buckets: List<ChartBucket>,
    /** Data before this time is hourly (the raw readings were rolled up); null if none in [fromMs]..[toMs]. */
    val hourlyUntilMs: Long?,
) {
    /** For the line: (time, mmol/L). */
    val points: List<Pair<Long, Double>> by lazy { buckets.map { it.t to it.avg } }

    companion object {
        /** Finest bucket asked for: one minute = every raw reading on its own. */
        const val MIN_BUCKET_MS = 60_000L

        /** Bucket for a window: like the chart's own downsampling, but at least a minute. */
        fun bucketFor(spanMs: Long): Long = maxOf(ChartMath.downsampleBucketMs(spanMs), MIN_BUCKET_MS)

        /**
         * What to load for a window [startMs]..[endMs] (the drawn window, forecast strip included), or null when
         * nothing is needed: the window lies within the in-memory history (from [historyFromMs]), or [current]
         * already covers it at least as finely.
         */
        fun request(startMs: Long, endMs: Long, historyFromMs: Long, current: ChartArchive?): Request? {
            if (startMs >= historyFromMs) return null
            val span = endMs - startMs
            val bucket = bucketFor(span)
            if (current != null && current.fromMs <= startMs && current.toMs >= minOf(endMs, historyFromMs) &&
                current.bucketMs <= bucket
            ) return null
            return Request(startMs - span, minOf(endMs + span, historyFromMs), bucket)
        }
    }

    /** Load readings in [fromMs, toMs) averaged per [bucketMs]. */
    data class Request(val fromMs: Long, val toMs: Long, val bucketMs: Long)
}

/** Readings averaged over one bucket (mmol/L): mean time [t], lowest, mean, highest, and how many. */
data class ChartBucket(val t: Long, val min: Double, val avg: Double, val max: Double, val n: Int)
