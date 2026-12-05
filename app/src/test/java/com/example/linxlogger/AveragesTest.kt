package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.stats.Averages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AveragesTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun points(n: Int, mmol: Double, status: Int = 0) =
        List(n) { RawPoint(it * 60_000L, mmol * MGDL_PER_MMOL, status, "x") }

    @Test fun fullDayAverage() {
        val s = Averages.average(points(1440, 6.1), Averages.DAY_MS)
        assertEquals(6.1, s.mmol!!, 1e-9)
        assertEquals(1.0, s.coverage, 1e-9)
    }

    @Test fun belowSeventyPercentIsNotEnough() {
        val s = Averages.average(points(1000, 6.0), Averages.DAY_MS)   // 69 %
        assertNull(s.mmol)
        assertEquals(1000 / 1440.0, s.coverage, 1e-9)
        assertEquals(6.0, Averages.average(points(1008, 6.0), Averages.DAY_MS).mmol!!, 1e-9)   // 70 %
    }

    @Test fun severeReadingsLeftOut() {
        val pts = points(200, 5.0) + points(40, 15.0, status = 0x08)   // sensor malfunction
        val s = Averages.average(pts, 240 * 60_000L)
        assertEquals(5.0, s.mmol!!, 1e-9)
        assertEquals(200 / 240.0, s.coverage, 1e-9)
    }

    @Test fun nightWindowIsTheLastCompletedOne() {
        // After 07:00: today's night.
        assertEquals(at("2026-12-05T03:00") to at("2026-12-05T07:00"), Averages.nightWindow(at("2026-12-05T07:00"), zone))
        assertEquals(at("2026-12-05T03:00") to at("2026-12-05T07:00"), Averages.nightWindow(at("2026-12-05T23:30"), zone))
        // Before 07:00 (also during the night): yesterday's.
        assertEquals(at("2026-12-04T03:00") to at("2026-12-04T07:00"), Averages.nightWindow(at("2026-12-05T05:00"), zone))
    }

    @Test fun nightWindowOnDstDay() {
        // 2026-03-29: 02:00 → 03:00 in Budapest — the window is still 03:00–07:00 local (4 h).
        val (start, end) = Averages.nightWindow(at("2026-03-29T09:00"), zone)
        assertEquals(at("2026-03-29T03:00"), start)
        assertEquals(4 * 3_600_000L, end - start)
    }

    @Test fun scaleIsClamped() {
        assertEquals(0f, Averages.scalePosition(2.0), 0f)
        assertEquals(0.5f, Averages.scalePosition(6.5), 1e-6f)
        assertEquals(1f, Averages.scalePosition(14.0), 0f)
    }
}
