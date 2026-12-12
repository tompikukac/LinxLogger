package com.example.linxlogger.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private val t = 1_000_000_000L
    private fun p(min: Int, v: Double) = History.Point(t + min * 60_000L, v)

    @Test fun mergeKeepsOnePointPerTimeAndOnlyThreeHours() {
        val merged = History.merge(listOf(p(0, 5.0), p(10, 6.0)), listOf(p(10, 6.5), p(200, 7.0)))
        assertEquals(listOf(p(200, 7.0)), merged.filter { it.timeMillis <= t + 20 * 60_000L } + merged.filter { it.timeMillis > t + 20 * 60_000L })
        assertEquals(1, merged.size)   // 0 and 10 min are more than 3 h before 200 min
        assertEquals(listOf(p(0, 5.0), p(10, 6.5)), History.merge(listOf(p(0, 5.0), p(10, 6.0)), listOf(p(10, 6.5))))
    }

    @Test fun encodeDecodeRoundTrip() {
        val pts = listOf(p(0, 5.6), p(5, 11.8))
        assertEquals(pts, History.decode(History.encode(pts)))
        assertEquals(emptyList<History.Point>(), History.decode(null))
        assertEquals(emptyList<History.Point>(), History.decode("garbage"))
    }

    @Test fun sparklineBreaksAtGapsAndColoursByRange() {
        val pts = listOf(p(0, 5.0), p(5, 5.5), p(40, 11.0), p(45, 12.0))   // 35-min gap between 5 and 40
        val l = Sparkline.layout(pts, t + 45 * 60_000L, 120, 20f)
        assertEquals(2, l.segments.size)
        assertEquals(Sparkline.colourOf(5.5), l.segments[0].colour)
        assertEquals(0xFFE89A9A.toInt(), l.segments[1].colour)            // 12.0 = red band
        assertTrue(l.segments[1].x2 > l.segments[0].x2)                    // later = further right
        assertEquals(100f, l.segments[1].x2, 0.01f)                        // newest at the right edge (size − pad)
        assertTrue(l.yOf(12.0) < l.yOf(5.0))                               // higher value = higher up
    }

    @Test fun wideLayoutFillsItsBox() {
        val pts = (0..35).map { p(-175 + it * 5, if (it == 35) 12.0 else 5.0) }   // 3 h, one point per 5 min
        val l = Sparkline.layout(pts, t, 0f, 10f, 440f, 190f)
        assertEquals(35, l.segments.size)
        assertEquals(440f, l.segments.last().x2, 0.01f)                    // newest at the right edge
        assertTrue(l.segments.first().x1 < 15f)                            // ~3 h earlier at the left edge
        assertEquals(10f, l.yOf(12.5), 0.01f)                              // highest point + 0.5 at the top
        assertEquals(190f, l.yOf(3.0), 0.01f)                              // 3.0 at the bottom
    }

    @Test fun roundFaceEdges() {
        val (l0, r0) = RoundFace.edges(225f, 10f)                          // widest at the centre line
        assertEquals(10f, l0, 0.01f); assertEquals(440f, r0, 0.01f)
        val (l1, r1) = RoundFace.edges(380f, 0f)                           // 155 px below the centre: half width 163.1
        assertEquals(225f - 163.1f, l1, 0.1f); assertEquals(225f + 163.1f, r1, 0.1f)
        val (l2, r2) = RoundFace.edges(449f, 30f)                          // near the bottom: never past the centre
        assertEquals(225f, l2, 0.01f); assertEquals(225f, r2, 0.01f)
    }

    @Test fun lonelyPointIsADot() {
        val l = Sparkline.layout(listOf(p(0, 5.0), p(60, 6.0)), t + 60 * 60_000L, 120, 20f)
        assertEquals(0, l.segments.size)
        assertEquals(2, l.dots.size)
    }
}
