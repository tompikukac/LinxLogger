package com.example.linxlogger

import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseForecast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class GlucoseForecastTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    /** One reading per minute for the last [count] minutes, value f(minutes relative to now). */
    private fun series(count: Int = 25, severeAt: Int? = null, f: (Int) -> Double) =
        (-(count - 1)..0).map { m -> DeltaPoint(now + m * min, f(m), m == severeAt) }

    @Test fun fitsAParabolaExactly() {
        val xs = (-10..0).map { it.toDouble() }
        val (a, b, c) = GlucoseForecast.fitParabola(xs, xs.map { 5 + 0.2 * it - 0.01 * it * it })!!
        assertEquals(5.0, a, 1e-9); assertEquals(0.2, b, 1e-9); assertEquals(-0.01, c, 1e-9)
    }

    @Test fun steadyRiseContinuesInAStraightLine() {
        val f = GlucoseForecast.of(series { 6.0 + 0.05 * it }, now)!!
        assertEquals(31, f.size)
        assertEquals(now + 30 * min, f.last().epochMillis)
        assertEquals(7.5, f.last().mmol, 0.01)
        assertEquals(GlucoseForecast.MIN_SPREAD + 0.9, f.last().spread, 0.01)
    }

    @Test fun slowingRiseLevelsOffAtThePeak() {
        // Rising 0.16 mmol/L/min now and slowing: peak 10.9 twenty minutes from now.
        val f = GlucoseForecast.of(series { 10.9 - 0.004 * (it - 20) * (it - 20) }, now)!!
        assertEquals(10.9, f.maxOf { it.mmol }, 0.01)
        assertEquals(f[20].mmol, f[30].mmol, 1e-9)      // flat after the turning point
        assertTrue(f.zipWithNext().all { (a, b) -> b.mmol >= a.mmol - 1e-9 })   // never comes back down
    }

    @Test fun slowingFallLevelsOffAtTheLow() {
        val f = GlucoseForecast.of(series { 4.4 + 0.003 * (it - 15) * (it - 15) }, now)!!
        assertEquals(4.4, f.minOf { it.mmol }, 0.01)
        assertTrue(f.zipWithNext().all { (a, b) -> b.mmol <= a.mmol + 1e-9 })
    }

    @Test fun speedingUpFallContinuesTheCurrentSlopeOnly() {
        // Falling faster and faster: the line keeps today's slope (−0.04/min), it doesn't run away.
        val f = GlucoseForecast.of(series { 7.0 - 0.04 * it - 0.002 * it * it }, now)!!
        assertEquals(7.0 - 0.04 * 30, f.last().mmol, 0.01)
    }

    @Test fun aRiseThatOnlyJustStartedSlowingStillGetsAStraightLine() {
        // A bell-shaped meal curve at its bend: over the last 20 min it hasn't clearly slowed yet.
        val f = GlucoseForecast.of(series { 6.2 + 4.7 * exp(-((it - 20) / 38.0).let { x -> x * x }) }, now)!!
        assertTrue(f.last().mmol > f[0].mmol + 2)
    }

    @Test fun staysWithinTheMeasurableRange() {
        val f = GlucoseForecast.of(series { 3.5 - 0.2 * it }, now)!!
        assertEquals(GlucoseForecast.MIN_MMOL, f.last().mmol, 1e-9)
    }

    @Test fun nothingWithoutEnoughBelievableReadings() {
        assertNull(GlucoseForecast.of(series(count = 11) { 6.0 }, now))                  // too few
        assertNull(GlucoseForecast.of(series { 6.0 }, now + 6 * min))                   // latest too old
        assertNull(GlucoseForecast.of(series(severeAt = -3) { 6.0 }, now))              // sensor fault
        assertNull(GlucoseForecast.of(series { if (it % 2 == 0) 6.0 else 7.0 }, now))   // jumpy: no clear shape
        val gap = series { 6.0 }.filter { it.epochMillis !in (now - 12 * min)..(now - 6 * min) }
        assertNull(GlucoseForecast.of(gap, now))                                         // 7-min gap
        assertNotNull(GlucoseForecast.of(series { 6.0 }, now + 5 * min))                // 5 min old is fine
        assertNull(GlucoseForecast.of(emptyList(), now))
    }
}
