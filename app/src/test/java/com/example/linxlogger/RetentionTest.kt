package com.example.linxlogger

import com.example.linxlogger.data.Aggregate
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.data.Retention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class RetentionTest {

    private val budapest = ZoneId.of("Europe/Budapest")
    private val mac = "DE:AD:BE:EF:00:01"
    private val hour = Retention.HOUR_MS
    private val day = Retention.DAY_MS

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0, zone: ZoneId = budapest) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun point(mgdl: Double, status: Int = 0, mac: String = this.mac) = RawPoint(0L, mgdl, status, mac)

    // ── boundaries ───────────────────────────────────────────────────────
    @Test fun hourStartIsUtcHour() {
        val t = millis(2026, 12, 4, 19, 42)
        assertEquals(millis(2026, 12, 4, 19, 0), Retention.hourStart(t))
        assertEquals(Retention.hourStart(t), Retention.hourStart(Retention.hourStart(t)))  // already aligned
    }

    @Test fun rawBoundaryIsAWholeHourAtLeast14DaysAgo() {
        val now = millis(2026, 12, 4, 19, 42)
        val b = Retention.rawBoundary(now)
        assertEquals(millis(2026, 11, 20, 19, 0), b)
        assert(now - b >= 14 * day && now - b < 14 * day + hour)
    }

    @Test fun readingJustInside14DaysIsKeptRaw() {
        val now = millis(2026, 12, 4, 19, 42)
        val b = Retention.rawBoundary(now)
        // 13 d 23 h 59 min old → not before the boundary
        assert(now - (14 * day - 60_000) >= b)
        // the last complete hour older than 14 days is processed
        assert(Retention.hourStart(now - 14 * day - hour) < b)
    }

    @Test fun hourlyBoundaryIsLocalMidnight60DaysAgo() {
        val now = millis(2026, 12, 4, 19, 42)
        assertEquals(millis(2026, 10, 5, 0, 0), Retention.hourlyBoundary(now, budapest))
    }

    // ── DST days ─────────────────────────────────────────────────────────
    @Test fun springForwardDayHas23Hours() {
        val d = LocalDate.of(2026, 3, 29)
        val len = Retention.dayStart(d.plusDays(1), budapest) - Retention.dayStart(d, budapest)
        assertEquals(23 * hour, len)
    }

    @Test fun fallBackDayHas25Hours() {
        val d = LocalDate.of(2026, 10, 25)
        val len = Retention.dayStart(d.plusDays(1), budapest) - Retention.dayStart(d, budapest)
        assertEquals(25 * hour, len)
    }

    @Test fun everyHourOfADstDayMapsToThatDay() {
        val d = LocalDate.of(2026, 10, 25)
        val start = Retention.dayStart(d, budapest)
        val hours = (0 until 25).map { start + it * hour }
        assert(hours.all { Retention.localDate(it, budapest) == d })
        assertEquals(d.plusDays(1), Retention.localDate(start + 25 * hour, budapest))
    }

    @Test fun localDateUsesLocalNotUtcMidnight() {
        // 00:30 local on 4 Dec = 23:30 UTC on 3 Dec
        assertEquals(LocalDate.of(2026, 12, 4), Retention.localDate(millis(2026, 12, 4, 0, 30), budapest))
    }

    // ── aggregation ──────────────────────────────────────────────────────
    @Test fun hourlyAverageMinMaxAndCount() {
        val a = Retention.aggregate(listOf(point(90.0), point(100.0), point(140.0)))!!
        assertEquals(110.0, a.avgMgdl, 1e-9)
        assertEquals(90.0, a.minMgdl, 0.0)
        assertEquals(140.0, a.maxMgdl, 0.0)
        assertEquals(3, a.count)
    }

    @Test fun severeReadingsAreExcluded() {
        val sensorMalfunction = 0x08
        val a = Retention.aggregate(listOf(point(100.0), point(400.0, status = sensorMalfunction), point(120.0)))!!
        assertEquals(110.0, a.avgMgdl, 1e-9)
        assertEquals(120.0, a.maxMgdl, 0.0)
        assertEquals(2, a.count)
    }

    @Test fun nonSevereStatusIsKept() {
        val batteryLow = 0x02
        assertEquals(2, Retention.aggregate(listOf(point(100.0), point(120.0, status = batteryLow)))!!.count)
    }

    @Test fun allSevereGivesNoAggregate() {
        assertNull(Retention.aggregate(listOf(point(100.0, status = 0x01), point(100.0, status = 0x20))))
        assertNull(Retention.aggregate(emptyList()))
    }

    @Test fun dailyIsWeightedByCount() {
        // A full hour at 100 and a 6-minute hour at 200: weighted ≠ simple mean (150).
        val full = Aggregate(100.0, 80.0, 120.0, 60, mac)
        val partial = Aggregate(200.0, 190.0, 250.0, 6, mac)
        val d = Retention.combine(listOf(full, partial))!!
        assertEquals((100.0 * 60 + 200.0 * 6) / 66, d.avgMgdl, 1e-9)
        assertEquals(80.0, d.minMgdl, 0.0)
        assertEquals(250.0, d.maxMgdl, 0.0)
        assertEquals(66, d.count)
    }

    @Test fun mergeIsOrderIndependent() {
        val a = Aggregate(100.0, 90.0, 110.0, 30, mac)
        val b = Aggregate(160.0, 150.0, 170.0, 10, mac)
        val ab = a.merge(b); val ba = b.merge(a)
        assertEquals(ab.avgMgdl, ba.avgMgdl, 1e-9)
        assertEquals(ab.count, ba.count)
    }

    @Test fun sensorLabelIsTheMajority() {
        val a = Retention.aggregate(listOf(point(100.0, mac = "A"), point(100.0, mac = "B"), point(100.0, mac = "B")))!!
        assertEquals("B", a.sensorMac)
    }

    @Test fun combineOfNothingIsNull() = assertNull(Retention.combine(emptyList()))
}
