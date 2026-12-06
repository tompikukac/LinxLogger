package com.example.linxlogger

import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.stats.DeltaBand.*
import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlucoseDeltaTest {

    private val t0 = 1_765_000_000_000L
    private fun p(min: Int, mmol: Double, severe: Boolean = false) = DeltaPoint(t0 + min * 60_000L, mmol, severe)
    /** One reading per minute, linear from [from] to [to] over [minutes]. */
    private fun series(from: Double, to: Double, minutes: Int = 15) =
        (0..minutes).map { p(it, from + (to - from) * it / minutes) }

    @Test fun bands() {
        val cases = mapOf(
            0.0 to STABLE, 0.5 to STABLE, -0.5 to STABLE,
            0.6 to CHANGING, 1.5 to CHANGING, -0.6 to CHANGING, -1.0 to CHANGING,
            1.6 to FAST, 2.5 to FAST, -1.1 to FAST, -1.5 to FAST,
            2.6 to VERY_FAST, 4.0 to VERY_FAST, -1.6 to VERY_FAST, -3.0 to VERY_FAST,
        )
        for ((d, band) in cases) assertEquals("$d", band, DeltaBand.of(d))
    }

    @Test fun bandsRobustToFloatNoise() {
        assertEquals(STABLE, DeltaBand.of(6.9 - 6.4))       // 0.5000000000000009
        assertEquals(CHANGING, DeltaBand.of(-(5.0 - 4.0)))   // −1.0
    }

    @Test fun differenceOfDisplayedValues() {
        // 5.24 shows as 5.2, 6.36 as 6.4 → +1.2 (raw difference 1.12 would round to +1.1)
        assertEquals(1.2, GlucoseDelta.of(listOf(p(0, 5.24), p(15, 6.36)))!!, 1e-9)
        assertEquals(-0.8, GlucoseDelta.of(series(6.0, 5.2))!!, 1e-9)
    }

    @Test fun picksReadingClosestTo15MinEarlier() {
        val pts = listOf(p(0, 4.0), p(2, 5.0), p(3, 6.0), p(17, 7.0))   // target = minute 2
        assertEquals(2.0, GlucoseDelta.of(pts)!!, 1e-9)
    }

    @Test fun toleratesTwoMissedMinutes() {
        assertEquals(1.0, GlucoseDelta.of(listOf(p(0, 5.0), p(13, 6.0)))!!, 1e-9)
        assertEquals(1.0, GlucoseDelta.of(listOf(p(0, 5.0), p(17, 6.0)))!!, 1e-9)
    }

    @Test fun nullWithoutAReadingNear15Min() {
        assertNull(GlucoseDelta.of(emptyList()))
        assertNull(GlucoseDelta.of(listOf(p(0, 5.0))))
        assertNull(GlucoseDelta.of(listOf(p(0, 5.0), p(12, 6.0))))   // only 12 min
        assertNull(GlucoseDelta.of(listOf(p(0, 5.0), p(18, 6.0))))   // 18 min
    }

    @Test fun nullWhenSevere() {
        assertNull(GlucoseDelta.of(listOf(p(0, 5.0), p(15, 6.0, severe = true))))
        assertNull(GlucoseDelta.of(listOf(p(0, 5.0, severe = true), p(15, 6.0))))
    }

    @Test fun text() {
        assertEquals("+1.2", GlucoseDelta.text(1.2))
        assertEquals("−0.8", GlucoseDelta.text(-0.8))
        assertEquals("+0.0", GlucoseDelta.text(0.0))
        assertEquals("+0.0", GlucoseDelta.text(-0.01))
        assertEquals("+3.4", GlucoseDelta.text(3.4))
    }
}
