package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.data.Retention
import com.example.linxlogger.stats.Bucket
import com.example.linxlogger.stats.CvBand
import com.example.linxlogger.stats.Moments
import com.example.linxlogger.stats.Variability
import com.example.linxlogger.stats.gmiBand
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sqrt

class VariabilityTest {
    private val zone = ZoneId.of("Europe/Budapest")
    private val H = 3_600_000L
    private val now = LocalDate.of(2026, 12, 6).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun momentsGiveMeanSdAndCv() {
        val m = Moments.of(listOf(90.0, 110.0, 90.0, 110.0))
        assertEquals(100.0, m.meanMgdl, 1e-9)
        assertEquals(10.0, m.sdMgdl, 1e-9)
        assertEquals(10.0, m.cv, 1e-9)
        // Merging buckets = the moments of all values together.
        val a = Moments.of(listOf(80.0, 100.0)); val b = Moments.of(listOf(120.0, 140.0, 60.0))
        val all = Moments.of(listOf(80.0, 100.0, 120.0, 140.0, 60.0))
        assertEquals(all.sdMgdl, (a + b).sdMgdl, 1e-9)
    }

    @Test fun trafficLightOnTheDisplayedValue() {
        assertEquals(CvBand.GOOD, CvBand.of(35.94))        // shows 35.9
        assertEquals(CvBand.BORDERLINE, CvBand.of(35.95))  // shows 36.0
        assertEquals(CvBand.BORDERLINE, CvBand.of(40.04))  // shows 40.0
        assertEquals(CvBand.HIGH, CvBand.of(40.05))        // shows 40.1
    }

    /** Full hours of alternating values [lo]/[hi] (mg/dL) for [hours] hours ending at [end]. */
    private fun hours(end: Long, hours: Int, lo: Double, hi: Double) = (1..hours).map { k ->
        Bucket(end - k * H, Moments.of(List(60) { if (it % 2 == 0) lo else hi }))
    }

    @Test fun periodNeeds70PercentAndGivesGmi() {
        val buckets = hours(now, 14 * 24, 90.0, 126.0)        // mean 108 mg/dL, SD 18 ⇒ CV 16.7 %
        val p14 = Variability.period(buckets, now, 14)
        val s = p14.stats!!
        assertEquals(108.0 / MGDL_PER_MMOL, s.meanMmol, 1e-9)
        assertEquals(18.0 / MGDL_PER_MMOL, s.sdMmol, 1e-9)
        assertEquals(100.0 / 6, s.cv, 1e-9)
        assertEquals(3.31 + 0.02392 * 108, s.gmiPercent, 1e-9)
        assertNull(Variability.period(buckets, now, 30).stats)   // 14 of 30 days < 70 %
        assertEquals(14.0 / 30, Variability.period(buckets, now, 30).coverage, 1e-9)
    }

    @Test fun weekComparison() {
        val thisWeek = hours(now, 7 * 24, 90.0, 110.0)                       // CV 10 %
        val lastWeek = hours(now - 7 * 24 * H, 7 * 24, 80.0, 120.0)          // CV 20 %
        val d = Variability.compute(thisWeek + lastWeek, now, zone)
        assertEquals(10.0, d.thisWeek!!, 1e-9)
        assertEquals(20.0, d.lastWeek!!, 1e-9)
    }

    @Test fun dailyTrendSkipsThinDaysAndPoolsSevenDays() {
        // 10 full days before today, but day -3 only 12 h (50 %).
        val today = LocalDate.of(2026, 12, 6)
        val buckets = (1..10).flatMap { back ->
            val day = today.minusDays(back.toLong())
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val n = if (back == 3) 12 else 24
            (0 until n).map { Bucket(start + it * H, Moments.of(List(60) { i -> if (i % 2 == 0) 90.0 else 110.0 })) }
        }
        val trend = Variability.daily(buckets, now, zone, days = 10)
        assertEquals(10, trend.size)
        assertEquals(today.minusDays(10), trend.first().date)
        assertEquals(today.minusDays(1), trend.last().date)
        assertNull(trend.first { it.date == today.minusDays(3) }.cv)
        assertEquals(10.0, trend.last().cv!!, 1e-9)
        // Rolling: the oldest days have < 7 days behind them in the data ⇒ only partly covered.
        assertNull(trend.first().rolling7)                 // 1 day of 7
        assertNotNull(trend.last().rolling7)               // 6.5 days of 7 ≥ 70 %
    }

    @Test fun dstDayCountsItsRealLength() {
        // 29 Mar 2026 has 23 h in Budapest: 23 full hours = 100 %.
        val day = LocalDate.of(2026, 3, 29)
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val buckets = (0 until 23).map { Bucket(start + it * H, Moments.of(List(60) { 100.0 + it % 2 * 20 })) }
        val trend = Variability.daily(buckets, day.plusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), zone, days = 1)
        assertNotNull(trend.single().cv)
    }

    @Test fun retentionKeepsSumOfSquares() {
        val pts = listOf(90.0, 110.0, 130.0).map { RawPoint(0, it, 0, "x") } + RawPoint(0, 400.0, 0x08, "x") // severe left out
        val a = Retention.aggregate(pts)!!
        assertEquals(90.0 * 90 + 110.0 * 110 + 130.0 * 130, a.sumSqMgdl!!, 1e-9)
        val b = Retention.aggregate(listOf(RawPoint(0, 100.0, 0, "x")))!!
        assertEquals(a.sumSqMgdl!! + 10_000.0, a.merge(b).sumSqMgdl!!, 1e-9)
        // An old aggregate without Σ² makes the merge unknown.
        assertNull(a.merge(b.copy(sumSqMgdl = null)).sumSqMgdl)
        val sd = sqrt((a.sumSqMgdl!! / 3) - 110.0 * 110.0)
        assertEquals(Moments.of(listOf(90.0, 110.0, 130.0)).sdMgdl, sd, 1e-9)
    }

    @Test fun gmiTrafficLightAndConversions() {
        assertEquals(CvBand.GOOD, gmiBand(6.94))          // shows 6.9
        assertEquals(CvBand.BORDERLINE, gmiBand(6.95))    // shows 7.0
        assertEquals(CvBand.BORDERLINE, gmiBand(8.04))    // shows 8.0
        assertEquals(CvBand.HIGH, gmiBand(8.05))          // shows 8.1
        assertEquals(53.0, Variability.percentToMmolMol(7.0), 0.5)
        assertEquals(64.0, Variability.percentToMmolMol(8.0), 0.5)
        assertEquals(7.0, Variability.gmiPercent(Variability.meanForGmi(7.0) * MGDL_PER_MMOL), 1e-9)
        assertEquals(8.6, Variability.meanForGmi(7.0), 0.05)
    }

    private fun fullDays(from: LocalDate, count: Int, mgdl: Double, skip: Set<LocalDate> = emptySet()) =
        (0 until count).map { from.plusDays(it.toLong()) }.filterNot { it in skip }.flatMap { day ->
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            (0 until 24).map { Bucket(start + it * H, Moments.of(List(60) { mgdl })) }
        }

    @Test fun dailyMeansAndRolling14() {
        val today = LocalDate.of(2026, 12, 6)
        val buckets = fullDays(today.minusDays(20), 20, 126.0)   // 20 full days at 7.0 mmol/L
        val trend = Variability.daily(buckets, now, zone, days = 20)
        assertEquals(126.0 / MGDL_PER_MMOL, trend.last().meanMmol!!, 1e-9)
        assertEquals(126.0 / MGDL_PER_MMOL, trend.last().rolling14Mmol!!, 1e-9)
        assertNull(trend.first().rolling14Mmol)   // only 1 of 14 days behind it
        val d = Variability.compute(buckets, now, zone)
        assertEquals(20, d.coveredDays90)
    }

    @Test fun monthlyGmiNeeds14CoveredDays() {
        // October: 20 full days; November: 10 full days; December so far: 5 full days.
        val buckets = fullDays(LocalDate.of(2026, 10, 1), 20, 144.0) +
            fullDays(LocalDate.of(2026, 11, 1), 10, 144.0) +
            fullDays(LocalDate.of(2026, 12, 1), 5, 144.0)
        val months = Variability.monthly(buckets, now, zone)
        assertEquals(12, months.size)
        assertEquals(YearMonth.of(2026, 12), months.last().month)
        assertEquals(true, months.last().current)
        val oct = months.first { it.month == YearMonth.of(2026, 10) }
        assertEquals(Variability.gmiPercent(144.0), oct.gmi!!, 1e-9)
        assertEquals(20, oct.coveredDays)
        assertNull(months.first { it.month == YearMonth.of(2026, 11) }.gmi)
        assertNull(months.last().gmi)
        assertEquals(5, months.last().coveredDays)
    }
}
