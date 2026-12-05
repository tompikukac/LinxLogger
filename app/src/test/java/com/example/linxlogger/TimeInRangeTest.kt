package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.stats.TimeInRange
import com.example.linxlogger.stats.TirLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeInRangeTest {
    private val day = 24 * 3_600_000L
    private fun pts(vararg spec: Pair<Double, Int>, status: Int = 0) =
        spec.flatMap { (mmol, n) -> List(n) { RawPoint(0, mmol * MGDL_PER_MMOL, status, "x") } }

    @Test fun fourBandsOnTheDisplayedValue() {
        // 3.86 shows 3.9 → mid; 7.84 shows 7.8 → mid; 7.85 shows 7.9 → mid-high; 10.04 → mid-high; 10.05 → high.
        val t = TimeInRange.of(pts(3.84 to 10, 3.86 to 290, 7.84 to 820, 7.85 to 100, 10.04 to 100, 10.05 to 120), day)!!
        assertEquals(10 / 1440.0, t.low, 1e-9)
        assertEquals(1110 / 1440.0, t.mid, 1e-9)
        assertEquals(200 / 1440.0, t.midHigh, 1e-9)
        assertEquals(120 / 1440.0, t.high, 1e-9)
        assertEquals(1.0, t.low + t.mid + t.midHigh + t.high, 1e-9)
        assertEquals(t.mid + t.midHigh, t.inRange, 1e-12)
    }

    @Test fun lowsAndHighsMerged() {
        val t = TimeInRange.of(pts(2.5 to 500, 3.5 to 500, 12.0 to 220, 15.0 to 220), day)!!
        assertEquals(1000 / 1440.0, t.low, 1e-9)
        assertEquals(440 / 1440.0, t.high, 1e-9)
    }

    @Test fun notEnoughDataAndSevereExcluded() {
        assertNull(TimeInRange.of(pts(6.0 to 1000), day))
        assertNull(TimeInRange.of(pts(6.0 to 1440, status = 0x08), day))
        val t = TimeInRange.of(pts(6.0 to 1100) + pts(20.0 to 300, status = 0x01), day)!!
        assertEquals(1.0, t.mid, 1e-9)
    }

    @Test fun segmentsKeepTinyBandsVisibleAndFillTheBar() {
        val s = TirLayout.segments(listOf(0.01, 0.12, 0.85, 0.02), 92f, 5f)
        assertEquals(92f, s.sum(), 1e-3f)
        assertTrue(s.all { it >= 4.5f })
        assertEquals(0f, TirLayout.segments(listOf(0.0, 0.1, 0.9, 0.0), 92f, 5f)[0], 0f)
    }

    @Test fun labelsSpreadButStayNearTheirSegment() {
        val y = TirLayout.spread(listOf(2f, 6f, 50f, 90f), 15f, 92f)
        y.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 15f - 1e-3f) }
        assertTrue(y.first() >= 7.5f && y.last() <= 84.5f)
        assertEquals(50f, y[2], 1e-3f)   // a label with room stays exactly at its segment
    }
}
