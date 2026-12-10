package com.example.linxlogger

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.service.NotificationContentBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationContentTest {

    private val now = 10_000_000_000L

    /** 15 steady readings, the last one [ageMin] minutes ago, ~5.6 mmol/L. */
    private fun readings(ageMin: Int = 0) = (0 until 15).map { i ->
        val offset = 1000 + i
        val t = now - ageMin * 60_000L - (14 - i) * 60_000L
        GlucoseReading(CgmRecord(offset, 101.0, 0, 0, 0, true), t)
    }

    @Test fun freshReadingShowsValueAndTrend() {
        val c = NotificationContentBuilder.build(BleState.Ready, readings(), now)
        assertEquals("5.6 mmol/L →", c.title)
        assertEquals("5.6 →", c.bigValue)
        assertEquals("", c.text)  // no filler text when all is well
        assertFalse(c.stale)
        assertEquals(now, c.whenMillis)
    }

    @Test fun staleReadingDropsTrendAndSaysHowOld() {
        val c = NotificationContentBuilder.build(BleState.Ready, readings(ageMin = 7), now)
        assertEquals("5.6 mmol/L", c.title)
        assertEquals("5.6", c.bigValue)  // no arrow on stale data
        assertEquals("last reading 7 min ago", c.text)
        assertTrue(c.stale)
    }

    @Test fun outOfReachKeepsLastValue() {
        val c = NotificationContentBuilder.build(BleState.WaitingForSensor(2, null), readings(ageMin = 1), now)
        assertEquals("5.6 mmol/L →", c.title)
        assertEquals("Waiting for the Linx app to reconnect", c.text)
        assertTrue(c.stale)
    }

    @Test fun noReadingsShowsStatusAsTitle() {
        val c = NotificationContentBuilder.build(BleState.SessionEnded(false, null), emptyList(), now)
        assertEquals("Sensor session ended — insert a new sensor", c.title)
        assertEquals("", c.text)
    }

    @Test fun firstConnectWithoutData() {
        val c = NotificationContentBuilder.build(BleState.Ready, emptyList(), now)
        assertEquals("Waiting for first reading", c.title)
        assertEquals(null, c.bigValue)
    }

    @Test fun colourFollowsTheMeasurementCard() {
        val fresh = NotificationContentBuilder.build(BleState.Ready, readings(), now)
        assertEquals(com.example.linxlogger.ui.GlucoseRange.IN_RANGE, fresh.range)
        assertFalse(fresh.grey)
        // Old reading: grey, no range colour.
        val old = NotificationContentBuilder.build(BleState.Ready, readings(ageMin = 7), now)
        assertTrue(old.grey)
        assertEquals(null, old.range)
        // Sensor fault: grey as well.
        assertTrue(NotificationContentBuilder.build(BleState.Ready, readings(), now, sensorFault = true).grey)
        // No reading: neither (burgundy).
        val none = NotificationContentBuilder.build(BleState.Connecting, emptyList(), now)
        assertFalse(none.grey)
        assertEquals(null, none.range)
    }

    /** 16 readings one minute apart, rising from [from] to [to] mg/dL, the last [ageMin] min ago. */
    private fun rising(from: Double, to: Double, ageMin: Int = 0, severeLast: Boolean = false) = (0..15).map { i ->
        val t = now - ageMin * 60_000L - (15 - i) * 60_000L
        val status = if (severeLast && i == 15) 0x08 else 0
        GlucoseReading(CgmRecord(1000 + i, from + (to - from) * i / 15, status, 0, 0, true), t)
    }

    @Test fun changeShownWithAFreshReading() {
        // 90 → 112 mg/dL = 5.0 → 6.2 mmol/L displayed
        val c = NotificationContentBuilder.build(BleState.Ready, rising(90.0, 112.0), now)
        assertEquals(1.2, c.delta!!, 1e-9)
    }

    @Test fun changeHiddenWhenStaleFaultyOrWithStatus() {
        assertEquals(null, NotificationContentBuilder.build(BleState.Ready, rising(90.0, 112.0, ageMin = 7), now).delta)
        assertEquals(null, NotificationContentBuilder.build(BleState.Ready, rising(90.0, 112.0), now, sensorFault = true).delta)
        assertEquals(null, NotificationContentBuilder.build(BleState.Ready, rising(90.0, 112.0, severeLast = true), now).delta)
        assertEquals(null, NotificationContentBuilder.build(BleState.WaitingForSensor(1, null), rising(90.0, 112.0), now).delta)
        assertEquals(null, NotificationContentBuilder.build(BleState.Ready, readings().takeLast(12), now).delta)  // only 11 min of data
    }

    @Test fun chartHoldsTheLastThreeHoursWithoutSevere() {
        val rs = (0..240).map { i ->   // 4 h, one per minute, the last one now; one severe reading
            val status = if (i == 200) 0x08 else 0
            GlucoseReading(CgmRecord(1000 + i, 100.0, status, 0, 0, true), now - (240 - i) * 60_000L)
        }
        val c = NotificationContentBuilder.build(BleState.Ready, rs, now + 30_000)
        val end = (now + 30_000) / 60_000 * 60_000
        assertEquals(end, c.chartEndMillis)                 // rounded down to the minute
        val inWindow = rs.count { it.epochMillis >= end - 3 * 3_600_000L }
        assertEquals(inWindow - 1, c.chart.size)            // the severe reading is left out
        assertFalse(c.chart.any { it.first == now - 40 * 60_000L })
    }

    @Test fun newSensorNotStartedAndWarmingUp() {
        val notStarted = NotificationContentBuilder.build(BleState.SensorNotStarted, emptyList(), now)
        assertEquals("New sensor not started yet — start it in the Linx app", notStarted.title)
        val session = com.example.linxlogger.ble.SessionInfo(com.example.linxlogger.ble.SessionStart(now - 20 * 60_000L), 360)
        val warming = NotificationContentBuilder.build(BleState.Ready, emptyList(), now, session = session)
        assertTrue(warming.title.startsWith("Sensor warming up — first reading around "))
        assertTrue(warming.title.endsWith("(in 40 min)"))
    }
}
