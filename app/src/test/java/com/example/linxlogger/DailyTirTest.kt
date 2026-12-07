package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.data.Retention
import com.example.linxlogger.data.TirCounts
import com.example.linxlogger.stats.DailyTir
import com.example.linxlogger.stats.RangeCounts
import com.example.linxlogger.stats.TirRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DailyTirTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val today = LocalDate.of(2026, 12, 6)
    private val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun day(d: LocalDate, status: Int = 0, mmol: (Int) -> Double) = (0 until 1440).map { m ->
        RawPoint(d.atStartOfDay(zone).toInstant().toEpochMilli() + m * 60_000L, mmol(m) * MGDL_PER_MMOL, status, "mac")
    }

    @Test fun bandsOnTheDisplayedValue() {
        // Hourly aggregates keep the consensus bands.
        assertEquals(TirCounts(1, 1, 2, 2, 1), TirCounts.of(listOf(2.94, 3.0, 3.86, 10.04, 10.05, 13.94, 13.95)))
    }

    @Test fun tirPageBandsMatchTheDashboard() {
        // Top → bottom: very high > 13.9, high 10.1–13.9, mid-high 7.9–10.0, in range 3.9–7.8, low < 3.9.
        assertEquals(TirRange.LOW, TirRange.of(2.5))
        assertEquals(TirRange.LOW, TirRange.of(3.84))        // shows 3.8
        assertEquals(TirRange.IN_RANGE, TirRange.of(3.85))   // shows 3.9
        assertEquals(TirRange.IN_RANGE, TirRange.of(7.84))   // shows 7.8
        assertEquals(TirRange.MID_HIGH, TirRange.of(7.85))   // shows 7.9
        assertEquals(TirRange.MID_HIGH, TirRange.of(10.04))  // shows 10.0
        assertEquals(TirRange.HIGH, TirRange.of(10.05))      // shows 10.1
        assertEquals(TirRange.HIGH, TirRange.of(13.94))
        assertEquals(TirRange.VERY_HIGH, TirRange.of(13.95))
        assertEquals(RangeCounts(listOf(1, 1, 2, 2, 1)), RangeCounts.of(listOf(2.9, 3.86, 7.8, 8.0, 10.0, 12.0, 14.0)))
    }

    @Test fun perDayBarsAndPeriodTotals() {
        // Yesterday: 12 h in range, 6 h mid-high, 6 h high. Day before: all in range. Today until noon: all low.
        val pts = day(today.minusDays(1)) { m -> if (m < 12 * 60) 6.0 else if (m < 18 * 60) 9.0 else 11.0 } +
            day(today.minusDays(2)) { 6.0 } +
            day(today) { 3.5 }.filter { it.epochMillis <= now }
        val r = DailyTir.compute(pts, now, zone, 7)
        assertEquals(7, r.perDay.size)
        assertEquals(today, r.perDay.last().date)
        assertTrue(r.perDay.last().today)
        assertEquals(0.5, r.perDay[5].share(TirRange.IN_RANGE), 1e-9)
        assertEquals(0.25, r.perDay[5].share(TirRange.MID_HIGH), 1e-9)
        assertEquals(0.75, r.perDay[5].target, 1e-9)          // 3.9–10.0
        assertEquals(0.25, r.perDay[5].share(TirRange.HIGH), 1e-9)
        assertEquals(1.0, r.perDay[4].share(TirRange.IN_RANGE), 1e-9)
        assertEquals(1.0, r.perDay[6].share(TirRange.LOW), 1e-9)
        assertEquals(r.share(TirRange.HIGH) + r.share(TirRange.VERY_HIGH), r.above, 1e-9)
        assertEquals(0, r.perDay[0].counts.total)
        // Totals = sum of the days; coverage over 6 full days + half of today.
        assertEquals(r.perDay.sumOf { it.counts.total }, r.counts.total)
        assertEquals((2 * 1440 + 721).toDouble() / (6 * 1440 + 720), r.coverage, 1e-9)
    }

    @Test fun severeReadingsLeftOut() {
        val r = DailyTir.compute(day(today.minusDays(1), status = 0x08) { 6.0 }, now, zone, 7)
        assertEquals(0, r.counts.total)
    }

    @Test fun aggregateKeepsTirCountsAndMergeAddsThem() {
        val a = Retention.aggregate(day(today) { m -> if (m < 30) 2.5 else 6.0 }.take(60))!!
        assertEquals(TirCounts(30, 0, 30, 0, 0), a.tir)
        assertEquals(TirCounts(60, 0, 60, 0, 0), a.merge(a).tir)
        assertNull(a.merge(a.copy(tir = null)).tir)   // unknown stays unknown
    }
}
