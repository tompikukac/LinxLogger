package com.example.linxlogger

import com.example.linxlogger.stats.ChangeBarScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeBarScaleTest {
    private fun f(d: Double) = ChangeBarScale.frac(d).toDouble()

    @Test fun zeroInTheCentreEndsAtTheEdges() {
        assertEquals(0.5, f(0.0), 1e-6)
        assertEquals(0.0, f(3.0), 1e-6)
        assertEquals(1.0, f(-2.0), 1e-6)
        assertEquals(0.0, f(9.0), 1e-6)      // beyond the ends: stays there
        assertEquals(1.0, f(-9.0), 1e-6)
    }

    @Test fun bandLimitsGetTheirShares() {
        assertEquals(0.5 - 0.20, f(0.5), 1e-6)     // steady = 40 % of the half
        assertEquals(0.5 - 0.325, f(1.5), 1e-6)    // + changing 25 %
        assertEquals(0.5 - 0.425, f(2.5), 1e-6)    // + fast 20 %
        assertEquals(0.5 + 0.20, f(-0.5), 1e-6)
        assertEquals(0.5 + 0.325, f(-1.0), 1e-6)
        assertEquals(0.5 + 0.425, f(-1.5), 1e-6)
    }

    @Test fun monotonicAndTheSteadyZoneIsStretched() {
        var last = -1.0
        for (i in 30 downTo -20) { val x = f(i / 10.0); assertTrue(x > last); last = x }
        // ±0.5 covers 40 % of the bar (linear scale: 20 %).
        assertEquals(0.40, f(-0.5) - f(0.5), 1e-6)
    }

    @Test fun gradientIsRedAtTheEndsGreenAroundZeroAndBlendsInSteps() {
        val g = ChangeBarScale.GRADIENT
        assertEquals(ChangeBarScale.TOP to 1f, g.first())
        assertEquals(ChangeBarScale.BOTTOM to 1f, g.last())
        assertTrue(g.contains(0.35 to 0f) && g.contains(-0.35 to 0f))
        assertTrue(g.zipWithNext().all { (a, b) -> a.first >= b.first })          // top to bottom
        assertTrue(g.all { it.second in 0f..1f })
        assertTrue(g.count { it.second > 0f && it.second < 1f } >= 10)           // blended, not two hard steps
    }
}
