package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.stats.Agp
import com.example.linxlogger.stats.TirBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AgpTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val today = LocalDate.of(2026, 12, 6)
    private val now = today.atTime(0, 0).atZone(zone).toInstant().toEpochMilli()

    /** One reading per minute for [days] full days before today; value from (day, minute of day). */
    private fun days(days: Int, status: Int = 0, mmol: (Int, Int) -> Double) = (1..days).flatMap { back ->
        val start = today.minusDays(back.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        (0 until 1440).map { m -> RawPoint(start + m * 60_000L, mmol(back, m) * MGDL_PER_MMOL, status, "x") }
    }

    @Test fun percentilesInterpolate() {
        val s = (1..11).map { it.toDouble() }
        assertEquals(1.0, Agp.percentile(s, 0.0), 1e-9)
        assertEquals(6.0, Agp.percentile(s, 0.5), 1e-9)
        assertEquals(1.5, Agp.percentile(s, 0.05), 1e-9)
        assertEquals(11.0, Agp.percentile(s, 1.0), 1e-9)
    }

    @Test fun consensusBandsOnTheDisplayedValue() {
        assertEquals(TirBand.VERY_LOW, TirBand.of(2.94))
        assertEquals(TirBand.LOW, TirBand.of(2.95))       // shows 3.0
        assertEquals(TirBand.LOW, TirBand.of(3.84))
        assertEquals(TirBand.IN_RANGE, TirBand.of(3.85))  // shows 3.9
        assertEquals(TirBand.IN_RANGE, TirBand.of(10.04))
        assertEquals(TirBand.HIGH, TirBand.of(10.05))     // shows 10.1
        assertEquals(TirBand.HIGH, TirBand.of(13.94))
        assertEquals(TirBand.VERY_HIGH, TirBand.of(13.95))
    }

    @Test fun slotsFollowLocalTimeOfDay() {
        val t = today.atTime(13, 44).atZone(zone).toInstant().toEpochMilli()
        assertEquals(13 * 4 + 2, Agp.slotOf(t, zone))
    }

    @Test fun flatDaysGiveFlatCurvesAndAllInRange() {
        val r = Agp.compute(days(14) { _, _ -> 6.0 }, now, zone, 14)
        assertEquals(96, r.slots.size)
        r.slots.forEach { s -> assertEquals(6.0, s!!.p50, 1e-9); assertEquals(6.0, s.p5, 1e-9); assertEquals(6.0, s.p95, 1e-9) }
        assertEquals(1.0, r.bands[TirBand.IN_RANGE]!!, 1e-9)
        assertEquals(14, r.coveredDays)
        assertTrue(r.reliable)
        assertEquals(0.0, r.cv!!, 1e-9)
    }

    @Test fun spreadAcrossDaysAndBandsSumToOne() {
        // Day k has value 4 + k/2 at every minute ⇒ per slot the values 4.5 … 11.0.
        val r = Agp.compute(days(14) { back, _ -> 4.0 + back / 2.0 }, now, zone, 14)
        val s = r.slots[40]!!
        assertTrue(s.p5 < s.p25 && s.p25 < s.p50 && s.p50 < s.p75 && s.p75 < s.p95)
        assertEquals(7.75, s.p50, 1e-6)
        assertEquals(1.0, r.bands.values.sum(), 1e-9)
        assertEquals(2.0 / 14, r.bands[TirBand.HIGH]!!, 1e-9)   // 10.5 and 11.0
    }

    @Test fun severeLeftOutAndThinSlotsEmpty() {
        val r = Agp.compute(days(3, status = 0x08) { _, _ -> 6.0 }, now, zone, 14)
        assertNull(r.meanMmol)
        assertTrue(r.slots.all { it == null })
        // 2 days ⇒ 2 days × 15 readings = 30 per slot: enough; but not reliable.
        val few = Agp.compute(days(2) { _, _ -> 6.0 }, now, zone, 14)
        assertFalse(few.reliable)
        assertEquals(2, few.coveredDays)
    }

    @Test fun gmiOnlyWithFourteenFullDays() {
        // 13 full days ⇒ no GMI (it would look like a lab value); 14 ⇒ GMI from the mean (6.0 mmol/L ≈ 5.9 %).
        assertNull(Agp.compute(days(13) { _, _ -> 6.0 }, now, zone, 14).gmi)
        val r = Agp.compute(days(14) { _, _ -> 6.0 }, now, zone, 14)
        assertEquals(14, r.coveredDays)
        assertEquals(3.31 + 0.02392 * 6.0 * MGDL_PER_MMOL, r.gmi!!, 1e-9)
        assertNotNull(Agp.compute(days(13) { _, _ -> 6.0 }, now, zone, 14).meanMmol)   // average still shown
    }

    @Test fun windowLimitsThePeriod() {
        val pts = days(20) { back, _ -> if (back > 14) 20.0 else 6.0 }
        assertEquals(0.0, Agp.compute(pts, now, zone, 14).bands[TirBand.VERY_HIGH]!!, 1e-9)
        assertEquals(6.0 / 20, Agp.compute(pts, now, zone, 30).bands[TirBand.VERY_HIGH]!!, 1e-9)
    }

    @Test fun chartTopFollowsThe95thPercentile() {
        fun slot(p95: Double) = com.example.linxlogger.stats.AgpSlot(4.0, 5.0, 6.0, 7.0, p95)
        assertEquals(12.0, Agp.chartTop(emptyList()), 1e-9)
        assertEquals(12.0, Agp.chartTop(listOf(null, null)), 1e-9)
        assertEquals(12.0, Agp.chartTop(listOf(slot(9.0), null)), 1e-9)       // floor 12
        assertEquals(14.0, Agp.chartTop(listOf(slot(11.6), slot(13.2))), 1e-9) // 13.2 + 0.5 → 14
        assertEquals(16.0, Agp.chartTop(listOf(slot(13.6))), 1e-9)            // 14.1 → 16
        assertEquals(22.0, Agp.chartTop(listOf(slot(25.0))), 1e-9)            // cap 22
    }
}
