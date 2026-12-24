package com.example.linxlogger

import com.example.linxlogger.ui.ChartMath
import com.example.linxlogger.ui.ChartViewport
import com.example.linxlogger.ui.ChartViewport.Companion.HOUR_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ChartViewportTest {
    private val now = 1_765_000_000_000L

    @Test fun forecastStripIsAFifthOfTheSpanAtMost30Min() {
        assertEquals(12 * 60_000L, ChartViewport(HOUR_MS).aheadMs)
        assertEquals(24 * 60_000L, ChartViewport(2 * HOUR_MS).aheadMs)
        assertEquals(30 * 60_000L, ChartViewport(3 * HOUR_MS).aheadMs)
        assertEquals(30 * 60_000L, ChartViewport(24 * HOUR_MS, 1_000L).aheadMs)
    }

    @Test fun presetsAreLiveAndHighlighted() {
        for (h in listOf(2, 8, 24, 168, 336)) {
            val vp = ChartViewport.preset(h)
            assertTrue(vp.isLive)
            assertEquals(h, ChartViewport.activePreset(vp))
            assertEquals(now, vp.end(now))
            assertEquals(now - h * HOUR_MS, vp.start(now))
        }
    }

    @Test fun zoomWhileLiveKeepsTheRightEdgeOnNow() {
        val vp = ChartViewport.transform(ChartViewport.preset(24), zoom = 3.0, focusFrac = 0.2, panFrac = 0.0, nowMs = now)
        assertTrue(vp.isLive)
        assertEquals(8 * HOUR_MS, vp.spanMs)
        assertEquals(8, ChartViewport.activePreset(vp))
    }

    @Test fun zoomIsClampedTo1HourAnd14Days() {
        assertEquals(HOUR_MS, ChartViewport.transform(ChartViewport.preset(2), 10.0, 0.5, 0.0, now).spanMs)
        assertEquals(80 * HOUR_MS, ChartViewport.transform(ChartViewport.preset(8), 0.1, 0.5, 0.0, now).spanMs)
        assertEquals(14 * 24 * HOUR_MS, ChartViewport.transform(ChartViewport.preset(168), 0.1, 0.5, 0.0, now).spanMs)
    }

    @Test fun presetLabels() {
        assertEquals(listOf("2 h", "8 h", "24 h", "7 d", "14 d"), ChartViewport.PRESET_HOURS.map(ChartViewport::presetLabel))
    }

    @Test fun dragBackLeavesLiveAndStaysInsideTheDay() {
        val back = ChartViewport.transform(ChartViewport.preset(2), 1.0, 0.5, panFrac = -1.0, nowMs = now)
        assertFalse(back.isLive)
        assertEquals(now - 2 * HOUR_MS, back.endMs)
        assertNull(ChartViewport.activePreset(back))
        // Far back: stops at the start of the 14-day window.
        val far = ChartViewport.transform(back, 1.0, 0.5, panFrac = -500.0, nowMs = now)
        assertEquals(now - 14 * 24 * HOUR_MS, far.start(now))
        // Forward past now: live again.
        assertTrue(ChartViewport.transform(far, 1.0, 0.5, panFrac = 500.0, nowMs = now).isLive)
    }

    @Test fun zoomAroundTheFingersWhenNotLive() {
        val vp = ChartViewport(4 * HOUR_MS, now - 10 * HOUR_MS)   // 4 h window ending 10 h ago
        val focusT = vp.start(now) + HOUR_MS                       // a quarter in
        val z = ChartViewport.transform(vp, 2.0, 0.25, 0.0, now)
        assertEquals(2 * HOUR_MS, z.spanMs)
        assertEquals(focusT, z.start(now) + z.spanMs / 4)
    }

    @Test fun tickStepFollowsTheWindow() {
        assertEquals(30, ChartViewport.tickStepMinutes(2 * HOUR_MS))
        assertEquals(60, ChartViewport.tickStepMinutes(5 * HOUR_MS))
        assertEquals(120, ChartViewport.tickStepMinutes(8 * HOUR_MS))
        assertEquals(180, ChartViewport.tickStepMinutes(24 * HOUR_MS))
        assertEquals(360, ChartViewport.tickStepMinutes(48 * HOUR_MS))
        assertEquals(1440, ChartViewport.tickStepMinutes(7 * 24 * HOUR_MS))
    }

    @Test fun halfHourTicksInLocalTime() {
        val budapest = TimeZone.getTimeZone("Europe/Budapest")
        val start = 1_764_590_400_000L + 10 * 60_000L   // 2025-12-01 13:10 local (UTC+1)
        val ticks = ChartMath.timeTicksMinutes(start, start + 2 * HOUR_MS, 30, budapest)
        val fmt = java.text.SimpleDateFormat("HH:mm").apply { timeZone = budapest }
        assertEquals(listOf("13:30", "14:00", "14:30", "15:00"), ticks.map { fmt.format(java.util.Date(it)) })
    }
}
