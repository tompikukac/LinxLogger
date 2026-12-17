package com.example.linxlogger.stats

/**
 * Vertical scale of the 15-min change bar — design E (user, 2026-12-17), shared by the value card and the
 * notification: +3.0 at the top, **0 in the centre**, −2.0 at the bottom, and each half split by the change
 * bands ([DeltaBand]) so the usual small changes get the room: steady 40 %, changing 25 %, fast 20 %,
 * very fast 15 % of that half. Pure, unit-tested.
 */
object ChangeBarScale {
    const val TOP = 3.0
    const val BOTTOM = -2.0
    /** (change, share of the half) — rising half, band limits +0.5 / +1.5 / +2.5. */
    private val UP = listOf(0.0 to 0.0, 0.5 to 0.40, 1.5 to 0.65, 2.5 to 0.85, 3.0 to 1.0)
    /** Falling half (falling turns faster sooner): −0.5 / −1.0 / −1.5. */
    private val DOWN = listOf(0.0 to 0.0, 0.5 to 0.40, 1.0 to 0.65, 1.5 to 0.85, 2.0 to 1.0)
    /** Band limits, drawn as small ticks. */
    val TICKS = listOf(2.5, 1.5, 0.5, -0.5, -1.0, -1.5)

    /** Position of [delta] on the bar: 0 = top (+3.0), 0.5 = zero, 1 = bottom (−2.0); beyond the ends stops there. */
    fun frac(delta: Double): Float {
        val f = if (delta >= 0) 0.5 - 0.5 * piece(delta.coerceAtMost(TOP), UP)
        else 0.5 + 0.5 * piece((-delta).coerceAtMost(-BOTTOM), DOWN)
        return f.toFloat()
    }

    private fun piece(x: Double, pts: List<Pair<Double, Double>>): Double {
        for (i in 1 until pts.size) {
            val (a, fa) = pts[i - 1]
            val (b, fb) = pts[i]
            if (x <= b) return fa + (x - a) / (b - a) * (fb - fa)
        }
        return 1.0
    }

    /**
     * Gradient (green around 0 → red at both ends; design G1, 2026-12-17): (change, red share 0…1) stops, top to
     * bottom — green within ±0.35, full red from +2.4 / −1.7, blended in [BLEND_STEPS] steps in between (the UI mixes
     * each step in Oklab, so the middle is a light neutral, not RGB's muddy brown).
     */
    val GRADIENT: List<Pair<Double, Float>> = buildList {
        add(TOP to 1f)
        addAll(blend(2.4, 0.35, fromRed = true))
        add(0.35 to 0f); add(-0.35 to 0f)
        addAll(blend(-0.35, -1.7, fromRed = false))
        add(BOTTOM to 1f)
    }
    private const val BLEND_STEPS = 8

    private fun blend(from: Double, to: Double, fromRed: Boolean) = (0 until BLEND_STEPS).map { i ->
        val t = i.toDouble() / BLEND_STEPS
        (from + (to - from) * t) to (if (fromRed) 1 - t else t).toFloat()
    }
}
