package com.example.linxlogger.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDataTest {
    private val t = 1_000_000_000L

    @Test fun freshUntil15MinAfterTheReading() {
        val d = WatchData("6.8↗", t)
        assertTrue(d.isFresh(t + 60_000L))
        assertTrue(d.isFresh(t + 15 * 60_000L - 1))
        assertFalse(d.isFresh(t + 15 * 60_000L))
        assertEquals(t + 15 * 60_000L, d.validUntilMillis)
    }

    @Test fun nothingReceivedOrStoppedIsNeverFresh() {
        assertFalse(WatchData(null, 0).isFresh(t))
        assertFalse(WatchData("--", t).isFresh(t))
        assertFalse(WatchData("--", t).hasReading)
    }

    @Test fun deltaTextIsSignedWithTypographicMinus() {
        assertEquals("+0.4", WatchData.deltaText(0.4))
        assertEquals("−0.6", WatchData.deltaText(-0.6))
        assertEquals("+0.0", WatchData.deltaText(0.0))
        assertEquals("+0.0", WatchData.deltaText(-0.04))
    }

    @Test fun gaugesClampToTheirScale() {
        assertEquals(15f, Gauge.GLUCOSE.clamp(22.2), 0f)
        assertEquals(2f, Gauge.GLUCOSE.clamp(1.9), 0f)
        assertEquals(-3f, Gauge.CHANGE.clamp(-4.2), 0f)
        assertEquals(0.4f, Gauge.CHANGE.clamp(0.4), 1e-6f)
    }

    @Test fun colourStepsMatchTheScales() {
        // one colour per equal step: glucose and average 1 mmol/L, change 0.5, TIR 10 %
        assertEquals(13, Gauge.GLUCOSE.colours.size)
        assertEquals(12, Gauge.CHANGE.colours.size)
        assertEquals(10, Gauge.TIR.colours.size)
        assertEquals(7, Gauge.AVERAGE.colours.size)
        // the change scale is symmetric around 0: same colour either side of the middle
        assertEquals(Gauge.CHANGE.colours[5], Gauge.CHANGE.colours[6])
    }

    @Test fun messageWithoutReadingKeepsTheLastValueAndTakesTheStatus() {
        val stored = WatchData("6.8→", 1_000L, mmol = 6.8, delta = 0.1, avgMmol = 7.0)
        val warm = WatchData(WatchData.NO_DATA, 0, status = WatchStatus.WARMING_UP, statusAtMillis = 9_000L)
        assertEquals(stored.copy(status = WatchStatus.WARMING_UP, statusAtMillis = 9_000L), warm.over(stored))
        val next = WatchData("6.9→", 2_000L, mmol = 6.9)
        assertEquals(next, next.over(stored))                       // a reading replaces everything
        assertEquals(warm, warm.over(WatchData(null, 0)))           // nothing stored yet
    }
}
