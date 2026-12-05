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
}
