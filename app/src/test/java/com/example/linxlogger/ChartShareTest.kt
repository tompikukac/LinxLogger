package com.example.linxlogger

import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ui.ChartShare
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** Caption above a shared chart picture: full date, span and unit, latest value only when live. */
class ChartShareTest {
    private val tz = TimeZone.getTimeZone("Europe/Budapest")
    private val en = Locale.UK
    private fun at(day: Int, h: Int, m: Int): Long =
        java.util.Calendar.getInstance(tz).apply { clear(); set(2026, 11, day, h, m) }.timeInMillis

    @Test fun sameDayLiveShowsDateSpanAndLatest() {
        val latest = GlucoseReading(CgmRecord(500, 108.0, 0, 0, 0, true), at(24, 23, 10))
        val c = ChartShare.caption(at(24, 21, 10), at(24, 23, 12), true, latest, tz, en)
        assertEquals("Thu 24 Dec 2026, 21:10 – 23:12", c.title)
        assertEquals("Latest 6.0 mmol/L at 23:10 · LinxLogger", c.subtitle)
    }

    @Test fun movedBackShowsUnitOnly() {
        val latest = GlucoseReading(CgmRecord(500, 108.0, 0, 0, 0, true), at(24, 23, 10))
        val c = ChartShare.caption(at(24, 9, 0), at(24, 11, 0), false, latest, tz, en)
        assertEquals("Thu 24 Dec 2026, 09:00 – 11:00", c.title)
        assertEquals("mmol/L · LinxLogger", c.subtitle)
    }

    @Test fun overMidnightNamesBothDays() {
        val c = ChartShare.caption(at(23, 21, 10), at(24, 5, 10), false, null, tz, en)
        assertEquals("23 Dec 21:10 – 24 Dec 2026 05:10", c.title)
    }

    @Test fun multiDayShowsDatesOnly() {
        val c = ChartShare.caption(at(10, 23, 10), at(24, 23, 10), true, null, tz, en)
        assertEquals("10 Dec – 24 Dec 2026", c.title)
        assertEquals("mmol/L · LinxLogger", c.subtitle)
    }
}
