package com.example.linxlogger

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.stats.AverageStat
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.stats.TimeInRange
import com.example.linxlogger.watch.WatchText
import com.example.linxlogger.watch.WatchValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTextTest {

    private val now = 10_000_000_000L

    /** [n] readings one minute apart ending at [now], each [mgdl] (+ [stepMgdl] per minute), optional status octet. */
    private fun readings(n: Int = 15, mgdl: Double = 101.0, stepMgdl: Double = 0.0, status: Int = 0) = (0 until n).map { i ->
        GlucoseReading(CgmRecord(1000 + i, mgdl + i * stepMgdl, if (i == n - 1) status else 0, 0, 0, true), now - (n - 1 - i) * 60_000L)
    }

    @Test fun steadyValueWithArrow() {
        // 101 mg/dL = 5.6; steady over 15 min ⇒ change +0.0; no averages yet ⇒ TIR/average null
        val v = WatchText.of(BleState.Ready, readings(), false, now)!!
        assertEquals(WatchValue("5.6→", now, mmol = 5.6, delta = 0.0), v.copy(history = emptyList()))
    }

    @Test fun gaugeNumbersAsDisplayed() {
        val averages = GlucoseAverages(day = AverageStat(6.44, 0.9), timeInRange = TimeInRange(0.02, 0.6, 0.216, 0.164), computed = true)
        val v = WatchText.of(BleState.Ready, readings(stepMgdl = 1.0, mgdl = 90.0), false, now, averages)!!
        assertEquals(5.8, v.mmol!!, 0.0)          // 104 mg/dL = 5.77 → 5.8
        assertEquals(0.8, v.delta!!, 1e-9)        // 104 − 90 = 14 mg/dL over 14 min: 5.8 − 5.0
        assertEquals(82, v.tirPercent)            // 0.6 + 0.216 = 81.6 % → 82
        assertEquals(6.4, v.avgMmol!!, 0.0)
    }

    @Test fun averageNullWhenNotEnoughOfTheDay() {
        val averages = GlucoseAverages(day = AverageStat(null, 0.5), timeInRange = null, computed = true)
        val v = WatchText.of(BleState.Ready, readings(), false, now, averages)!!
        assertNull(v.avgMmol)
        assertNull(v.tirPercent)
    }

    @Test fun fastRiseUsesDoubleArrow() {
        // +4 mg/dL per minute ≈ 0.22 mmol/L/min ⇒ ⇈
        assertEquals("6.6⇈", WatchText.of(BleState.Ready, readings(stepMgdl = 4.0, mgdl = 63.0), false, now)!!.text)
    }

    @Test fun tooFewReadingsMeansNoArrow() {
        assertEquals("5.6", WatchText.of(BleState.Ready, readings(n = 3), false, now)!!.text)
    }

    @Test fun severeReadingOrSensorFaultIsMarked() {
        // status bit 3 = sensor malfunction (severe)
        assertEquals("5.6!", WatchText.of(BleState.Ready, readings(status = 0x08), false, now)!!.text)
        val fault = WatchText.of(BleState.Ready, readings(), true, now)!!
        assertEquals("5.6!", fault.text)
        assertNull(fault.delta)  // no change from an unreliable reading
    }

    @Test fun noReadingSendsNothing() {
        assertNull(WatchText.of(BleState.Ready, emptyList(), false, now))
    }

    @Test fun disconnectAndSessionEndSendNoData() {
        assertEquals(WatchValue("--", now), WatchText.of(BleState.Disconnected, readings(), false, now))
        assertEquals("--", WatchText.of(BleState.SessionEnded(false, now), readings(), false, now)!!.text)
    }

    @Test fun waitingForSensorKeepsLastValue() {
        // the watch lets it expire after 15 min by itself
        assertEquals("5.6→", WatchText.of(BleState.WaitingForSensor(1, null), readings(), false, now)!!.text)
    }

    @Test fun sendOnChangeOrTenMinuteHeartbeat() {
        val first = WatchValue("5.6→", now)
        assertTrue(WatchText.shouldSend(null, first))
        assertFalse(WatchText.shouldSend(first, WatchValue("5.6→", now + 9 * 60_000L)))
        assertTrue(WatchText.shouldSend(first, WatchValue("5.6→", now + 10 * 60_000L)))
        assertTrue(WatchText.shouldSend(first, WatchValue("5.7→", now + 60_000L)))
        assertTrue(WatchText.shouldSend(first, WatchValue("5.6↗", now + 60_000L)))
        // same text, but the change or TIR shown on the watch moved
        assertTrue(WatchText.shouldSend(first, WatchValue("5.6→", now + 60_000L, delta = 0.1)))
        assertTrue(WatchText.shouldSend(first, WatchValue("5.6→", now + 60_000L, tirPercent = 80)))
    }

    @Test fun historyIsThreeHoursInFiveMinuteSteps() {
        val r = readings(n = 240)  // 4 h, one per minute
        val h = WatchText.history(r, now)
        assertEquals(36, h.size)                      // 3 h / 5 min
        assertEquals(now, h.last().first)             // newest per step
        assertTrue(h.first().first > now - 3 * 3_600_000L)
        assertEquals(5.6, h.first().second, 0.0)
    }

    @Test fun historyLeavesSevereOutAndDoesNotTriggerSends() {
        val r = readings(n = 3, status = 0x08)       // the newest (now) is severe
        assertEquals(listOf(now - 60_000L to 5.6), WatchText.history(r, now))
        val a = WatchValue("5.6→", now, history = listOf(now to 5.6))
        assertFalse(WatchText.shouldSend(a, a.copy(timeMillis = now + 60_000L, history = emptyList())))
    }

    @Test fun noDataIsSentOnceNotRepeated() {
        val off = WatchValue("--", now)
        assertTrue(WatchText.shouldSend(WatchValue("5.6→", now - 60_000L), off))
        assertFalse(WatchText.shouldSend(off, WatchValue("--", now + 60 * 60_000L)))
    }
}
