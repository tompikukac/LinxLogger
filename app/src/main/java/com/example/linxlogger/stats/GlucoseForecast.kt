package com.example.linxlogger.stats

import kotlin.math.sqrt

/** One forecast point: time, expected value and the half-width of the band around it (mmol/L). */
data class ForecastPoint(val epochMillis: Long, val mmol: Double, val spread: Double)

/**
 * The next 30 minutes of glucose, continued from the last 20 (design B, user 2026-12-24 — a rough
 * hint like the trend arrow, not for treatment decisions; the app knows nothing about food or insulin).
 *
 * A parabola is fitted to the recent readings (least squares, minutes relative to the latest one):
 * - **slowing down** (slope and curvature point opposite ways): the parabola runs to its turning
 *   point — the expected peak or low — and stays flat there (a parabola would come back down);
 * - **steady or speeding up**: the current slope continues in a straight line (a parabola would
 *   run away).
 * The band starts at the fit's typical error and widens by [SPREAD_PER_MIN] each minute.
 *
 * Nothing is forecast unless it's believable: at least [MIN_POINTS] readings in the window, no gap
 * longer than [MAX_GAP_MS], the latest at most [MAX_AGE_MS] old, no sensor fault among them, and
 * the curve fitting them within [MAX_RMS].
 */
object GlucoseForecast {
    /** Short enough that a slowing rise shows within minutes, long enough to smooth sensor noise. */
    const val FIT_WINDOW_MS = 20 * 60_000L
    const val HORIZON_MS = 30 * 60_000L
    const val MIN_POINTS = 12
    const val MAX_GAP_MS = 5 * 60_000L
    const val MAX_AGE_MS = 5 * 60_000L
    /** Typical distance of the readings from the fitted curve, above which the shape is unclear. */
    const val MAX_RMS = 0.35
    const val MIN_SPREAD = 0.1
    const val SPREAD_PER_MIN = 0.03
    const val MIN_MMOL = 2.2
    const val MAX_MMOL = 22.2

    /** One point per minute from the latest reading to [HORIZON_MS] after it, or null. [points] in time order. */
    fun of(points: List<DeltaPoint>, nowMs: Long): List<ForecastPoint>? {
        val last = points.lastOrNull() ?: return null
        if (nowMs - last.epochMillis > MAX_AGE_MS) return null
        val window = points.filter { it.epochMillis >= last.epochMillis - FIT_WINDOW_MS }
        if (window.size < MIN_POINTS || window.any { it.severe }) return null
        if (window.zipWithNext().any { (a, b) -> b.epochMillis - a.epochMillis > MAX_GAP_MS }) return null

        val xs = window.map { (it.epochMillis - last.epochMillis) / 60_000.0 }
        val ys = window.map { it.mmol }
        val (a, b, c) = fitParabola(xs, ys) ?: return null
        val rms = sqrt(xs.indices.sumOf { val e = ys[it] - (a + b * xs[it] + c * xs[it] * xs[it]); e * e } / xs.size)
        if (rms > MAX_RMS) return null

        // Turning point ahead only when slowing down: slope b and curvature c of opposite sign.
        val turn = if (b * c < 0) -b / (2 * c) else null
        val minutes = (HORIZON_MS / 60_000).toInt()
        return (0..minutes).map { m ->
            val v = when {
                turn == null -> a + b * m
                m <= turn -> a + b * m + c * m * m
                else -> a + b * turn + c * turn * turn
            }
            ForecastPoint(last.epochMillis + m * 60_000L, v.coerceIn(MIN_MMOL, MAX_MMOL), maxOf(rms, MIN_SPREAD) + SPREAD_PER_MIN * m)
        }
    }

    /** Least-squares y = a + b·x + c·x², or null if the x values can't define a parabola. */
    internal fun fitParabola(xs: List<Double>, ys: List<Double>): Triple<Double, Double, Double>? {
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
        var t0 = 0.0; var t1 = 0.0; var t2 = 0.0
        for (i in xs.indices) {
            val x = xs[i]; val x2 = x * x; val y = ys[i]
            s0 += 1; s1 += x; s2 += x2; s3 += x2 * x; s4 += x2 * x2
            t0 += y; t1 += x * y; t2 += x2 * y
        }
        // Normal equations [s0 s1 s2; s1 s2 s3; s2 s3 s4] · (a, b, c) = (t0, t1, t2), by Cramer's rule.
        fun det(m: Array<DoubleArray>) =
            m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
                m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
                m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])
        val m = arrayOf(doubleArrayOf(s0, s1, s2), doubleArrayOf(s1, s2, s3), doubleArrayOf(s2, s3, s4))
        val d = det(m)
        if (kotlin.math.abs(d) < 1e-9) return null
        val rhs = doubleArrayOf(t0, t1, t2)
        fun col(k: Int) = det(Array(3) { r -> DoubleArray(3) { cc -> if (cc == k) rhs[r] else m[r][cc] } })
        return Triple(col(0) / d, col(1) / d, col(2) / d)
    }
}
