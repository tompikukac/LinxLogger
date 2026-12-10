package com.example.linxlogger

import com.example.linxlogger.ui.ChartMath
import com.example.linxlogger.ui.GlucoseRange
import com.example.linxlogger.ui.GlucoseRange.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.TimeZone

class ChartMathTest {

    private val budapest = TimeZone.getTimeZone("Europe/Budapest")
    private fun local(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm").apply { timeZone = budapest }.format(ms)

    @Test fun yRangeKeepsDefaultScale() = assertEquals(3.0 to 12.0, ChartMath.yRange(listOf(5.6, 7.2)))

    @Test fun yRangeWidensForLowsAndHighs() = assertEquals(2.0 to 17.0, ChartMath.yRange(listOf(2.4, 16.1)))

    @Test fun yRangeEmpty() = assertEquals(3.0 to 12.0, ChartMath.yRange(emptyList()))

    @Test fun yTicksEvenNumbers() = assertEquals(listOf(4, 6, 8, 10, 12), ChartMath.yTicks(3.0, 12.0))

    @Test fun segmentsBreakAtGaps() {
        val m = 60_000L
        val pts = listOf(0L, m, 2 * m, 10 * m, 11 * m).map { it to 5.0 }
        assertEquals(listOf(3, 2), ChartMath.segments(pts).map { it.size })
    }

    @Test fun segmentsEmpty() = assertEquals(0, ChartMath.segments(emptyList()).size)

    @Test fun timeTicksOnLocalThreeHourMarks() {
        val end = 1_796_400_000_000L       // 2026-12-04 17:00 Budapest (UTC+1)
        val start = end - 24 * 3_600_000L
        val labels = ChartMath.timeTicks(start, end, 3, budapest).map(::local)
        assertEquals(8, labels.size)
        assertEquals("2026-12-03 18:00", labels.first())
        assertEquals("2026-12-04 15:00", labels.last())
    }

    @Test fun timeTicksAcrossDstChangeStayOnTheHour() {
        // 2026-03-29 02:00 → 03:00 in Budapest
        val start = SimpleDateFormat("yyyy-MM-dd HH:mm").apply { timeZone = budapest }.parse("2026-03-28 22:10")!!.time
        val end = start + 12 * 3_600_000L
        val labels = ChartMath.timeTicks(start, end, 3, budapest).map(::local)
        assertEquals(listOf("2026-03-29 00:00", "2026-03-29 03:00", "2026-03-29 06:00", "2026-03-29 09:00"), labels)
    }

    private fun at(s: String) = SimpleDateFormat("yyyy-MM-dd HH:mm").apply { timeZone = budapest }.parse(s)!!.time

    @Test fun midnightsInsideTheWindow() {
        assertEquals(listOf("2026-12-07 00:00"),
            ChartMath.midnights(at("2026-12-06 21:00"), at("2026-12-07 03:00"), budapest).map(::local))
        // Inside one day: none.
        assertEquals(emptyList<Long>(), ChartMath.midnights(at("2026-12-06 14:00"), at("2026-12-06 16:00"), budapest))
        // A window that starts exactly at midnight has no divider at its left edge.
        assertEquals(emptyList<Long>(), ChartMath.midnights(at("2026-12-07 00:00"), at("2026-12-07 08:00"), budapest))
    }

    @Test fun midnightsAcrossDstChanges() {
        assertEquals(listOf("2026-03-29 00:00", "2026-03-30 00:00"),
            ChartMath.midnights(at("2026-03-28 20:00"), at("2026-03-30 02:00"), budapest).map(::local))
        assertEquals(listOf("2026-10-25 00:00", "2026-10-26 00:00"),
            ChartMath.midnights(at("2026-10-24 20:00"), at("2026-10-26 02:00"), budapest).map(::local))
    }

    private val m = 60_000L
    private fun runs(vararg v: Double) = ChartMath.rangeRuns(v.mapIndexed { i, x -> i * m to x })

    @Test fun rangeRunsSingleBandIsOneRun() {
        val r = runs(5.0, 6.0, 7.0)
        assertEquals(listOf(IN_RANGE), r.map { it.first })
        assertEquals(3, r[0].second.size)
    }

    @Test fun rangeRunsSplitAtTheBoundary() {
        val r = runs(9.05, 11.05)             // crosses 10.05 halfway
        assertEquals(listOf(UPPER, HIGH), r.map { it.first })
        val crossing = r[0].second.last()
        assertEquals(30_000L, crossing.first)
        assertEquals(10.05, crossing.second, 1e-9)
        assertEquals(crossing, r[1].second.first())   // runs join without a gap
    }

    @Test fun rangeRunsBigJumpPassesEveryBand() {
        assertEquals(listOf(VERY_LOW, LOW, IN_RANGE, UPPER, HIGH, VERY_HIGH), runs(2.5, 14.0).map { it.first })
        assertEquals(listOf(VERY_HIGH, HIGH, UPPER, IN_RANGE, LOW, VERY_LOW), runs(14.0, 2.5).map { it.first })
    }

    @Test fun rangeRunsSinglePoint() = assertEquals(listOf(LOW to listOf(0L to 3.5)), runs(3.5))

    @Test fun rangeRunsAgreeWithTheCard() {
        // Every point of a run belongs to that run's band (boundary points sit on the edge).
        for ((band, run) in runs(6.0, 3.2, 2.7, 4.4, 8.5, 12.0, 13.6, 9.0, 7.0)) {
            for ((_, v) in run.drop(1).dropLast(1)) assertEquals(band, GlucoseRange.of(v))
        }
    }

    @Test fun downsampleAveragesPerBucketAndKeepsGaps() {
        val min = 60_000L
        val pts = (0 until 10).map { it * min to it.toDouble() } + (30 until 35).map { it * min to 10.0 }
        val d = ChartMath.downsample(pts, 5 * min)
        // 0–4, 5–9, then the gap (no buckets 10–29), then 30–34.
        assertEquals(listOf(2.0, 7.0, 10.0), d.map { it.second })
        assertEquals(listOf(2 * min, 7 * min, 32 * min), d.map { it.first })
        assertEquals(pts, ChartMath.downsample(pts, 0))
    }

    @Test fun downsampleBucketBySpan() {
        val h = 3_600_000L
        assertEquals(0L, ChartMath.downsampleBucketMs(24 * h))
        assertEquals(2 * 60_000L, ChartMath.downsampleBucketMs(48 * h))
        assertEquals(5 * 60_000L, ChartMath.downsampleBucketMs(7 * 24 * h))
    }

    @Test fun nearestPointToATap() {
        val m = 60_000L
        val pts = listOf(0L to 5.0, m to 5.5, 2 * m to 6.0, 10 * m to 7.0)
        assertEquals(m to 5.5, ChartMath.nearest(pts, m + 20_000, m))
        assertEquals(2 * m to 6.0, ChartMath.nearest(pts, m + 40_000, m))
        assertEquals(0L to 5.0, ChartMath.nearest(pts, -30_000, m))         // before the first
        assertEquals(10 * m to 7.0, ChartMath.nearest(pts, 10 * m + 50_000, m)) // after the last
        assertEquals(m to 5.5, ChartMath.nearest(pts, m + 30_000, m))       // tie → older
        assertEquals(null, ChartMath.nearest(pts, 6 * m, m))                // inside a gap
        assertEquals(null, ChartMath.nearest(emptyList(), 0, m))
    }
}
