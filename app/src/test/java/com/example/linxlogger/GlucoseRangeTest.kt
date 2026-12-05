package com.example.linxlogger

import com.example.linxlogger.ui.GlucoseRange
import com.example.linxlogger.ui.GlucoseRange.*
import org.junit.Assert.assertEquals
import org.junit.Test

class GlucoseRangeTest {

    private fun check(expected: GlucoseRange, vararg values: Double) =
        values.forEach { assertEquals("$it mmol/L", expected, GlucoseRange.of(it)) }

    @Test fun veryLow() = check(VERY_LOW, 1.5, 2.9, 2.94)
    @Test fun low() = check(LOW, 2.95, 3.0, 3.5, 3.8, 3.84)
    @Test fun inRange() = check(IN_RANGE, 3.86, 3.9, 6.2, 7.8, 7.84)
    @Test fun upper() = check(UPPER, 7.85, 7.9, 9.0, 10.0, 10.04)
    @Test fun high() = check(HIGH, 10.05, 10.1, 11.4, 13.0)
    @Test fun veryHigh() = check(VERY_HIGH, 13.1, 14.8, 22.0)

    /** The colour must agree with the number on screen (one decimal). */
    @Test fun usesDisplayedValue() {
        assertEquals(IN_RANGE, GlucoseRange.of(3.86))   // shown as 3.9
        assertEquals(HIGH, GlucoseRange.of(13.04))      // shown as 13.0
        assertEquals(IN_RANGE, GlucoseRange.of(7.84))   // shown as 7.8
    }
}
