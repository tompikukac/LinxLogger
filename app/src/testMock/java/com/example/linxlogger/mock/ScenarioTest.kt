package com.example.linxlogger.mock

import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.stats.DeltaBand
import com.example.linxlogger.stats.DeltaPoint
import com.example.linxlogger.stats.GlucoseDelta
import com.example.linxlogger.ui.GlucoseRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Scenario engine + byte encoding of the simulated sensor (M19), without the pipeline. */
class ScenarioTest {

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun recordBytesEqualACapturedRealRecord() {
        // Captured from the sensor: 82 mg/dL at offset 11 777, no status bits.
        assertArrayEquals(hex("0A A0 52 00 01 2E 00 00 EA 75"), MockEncoding.record(MockRecord(11_777, 82)))
    }

    @Test fun encodedValuesParseBack() {
        val r = CgmParser.parseMeasurements(MockEncoding.record(MockRecord(42, 250, status = 0x08, calTemp = 0x10, warning = 0x02))).single()
        assertEquals(42, r.timeOffsetMin); assertEquals(250.0, r.mgdl, 0.0)
        assertEquals(0x08, r.status); assertEquals(0x10, r.calTemp); assertEquals(0x02, r.warning)
        assertTrue(r.crcOk)
        assertFalse(CgmParser.parseMeasurements(MockEncoding.record(MockRecord(42, 250), corruptCrc = true)).single().crcOk)

        val st = CgmParser.parseStatus(MockEncoding.status(11_816, 0x01))!!
        assertEquals(11_816, st.timeOffsetMin); assertEquals(0x01, st.annunciation.status)
        assertEquals(360, CgmParser.parseSessionRunTimeHours(MockEncoding.runTime(360)))
    }

    @Test fun sessionStartRoundTripsInSummerAndWinter() {
        val zone = ZoneId.of("Europe/Budapest")
        for (ms in listOf(1_782_900_000_000L /* July */, T0 /* December */)) {
            assertEquals(ms, CgmParser.parseSessionStart(MockEncoding.sessionStart(ms, zone))!!.epochMillis)
        }
    }

    @Test fun sameSeedSameValuesOtherSeedOtherValues() {
        val a = (0..1440).map { ScenarioEngine.mmol(Scenario.NORMAL_DAY, 7, it) }
        assertEquals(a, (0..1440).map { ScenarioEngine.mmol(Scenario.NORMAL_DAY, 7, it) })
        assertNotEquals(a, (0..1440).map { ScenarioEngine.mmol(Scenario.NORMAL_DAY, 8, it) })
        assertTrue(a.all { it in 4.0..11.0 })
    }

    @Test fun lowsAndHighsCrossEveryBand() {
        val bands = (0 until 180).map { GlucoseRange.of(ScenarioEngine.mmol(Scenario.LOWS_AND_HIGHS, 1, it)) }.toSet()
        assertEquals(GlucoseRange.entries.toSet(), bands)
    }

    @Test fun fastChangesGiveDoubleArrowsAndVeryFastDelta() {
        fun pts(endInCycle: Int) = (endInCycle - 14..endInCycle).map { it to round(ScenarioEngine.mmol(Scenario.FAST_CHANGES, 1, it)) }
        assertEquals(Trend.RISING_FAST, Trend.from(pts(55)))
        assertEquals(Trend.FALLING_FAST, Trend.from(pts(100)))
        fun delta(end: Int) = GlucoseDelta.of(listOf(end - 15, end).map {
            DeltaPoint(it * 60_000L, round(ScenarioEngine.mmol(Scenario.FAST_CHANGES, 1, it)), severe = false)
        })!!
        assertEquals(DeltaBand.VERY_FAST, DeltaBand.of(delta(55)))
        assertEquals(DeltaBand.VERY_FAST, DeltaBand.of(delta(100)))
    }

    @Test fun replayRunsAtTheChosenSpeedButNeverAheadOfNow() {
        val s = ScenarioEngine.newSession(Scenario.NORMAL_DAY, 1, speed = 60, sensorIndex = 1, now = T0)
        assertEquals(0, s.replayFrom)
        assertEquals(0, s.cursor(T0))
        assertEquals(60, s.cursor(T0 + 60_000))            // one reading per second
        val real = s.cursor(T0 + 10 * 3_600_000L)            // long after: real time
        assertEquals(((T0 + 10 * 3_600_000L - s.startMillis) / 60_000).toInt(), real)
        assertFalse(s.replaying(T0 + 10 * 3_600_000L))
        val live = ScenarioEngine.newSession(Scenario.NORMAL_DAY, 1, Speed.LIVE, 1, T0)
        assertEquals(ScenarioEngine.HISTORY_MIN, live.cursor(T0))
    }

    private fun round(mmol: Double) = Math.round(mmol * MGDL_PER_MMOL) / MGDL_PER_MMOL
}
