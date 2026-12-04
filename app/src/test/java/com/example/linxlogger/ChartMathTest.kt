package com.example.linxlogger

import com.example.linxlogger.ui.ChartMath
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
}
