package com.example.linxlogger

import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.Gap
import com.example.linxlogger.ble.SensorStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Test vectors captured from a real Linx CGM on 2026-12-03. */
class CgmParserTest {

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun parsesSingleRecord() {
        val r = CgmParser.parseMeasurements(hex("0A A0 52 00 01 2E 00 00 EA 75")).single()
        assertEquals(82.0, r.mgdl, 0.0)
        assertEquals(4.55, r.mmol, 0.01)
        assertEquals(0x2E01, r.timeOffsetMin)
        assertEquals(0, r.status)
        assertEquals(0, r.warning)
        assertTrue(r.crcOk)
    }

    @Test
    fun parsesMultipleRecordsPerNotification() {
        val recs = CgmParser.parseMeasurements(
            hex("0A A0 5A 00 27 2E 00 00 7F 68 0A A0 5A 00 28 2E 00 00 91 BC")
        )
        assertEquals(listOf(0x2E27, 0x2E28), recs.map { it.timeOffsetMin })
        assertTrue(recs.all { it.crcOk })
    }

    @Test
    fun detectsBadCrc() {
        val r = CgmParser.parseMeasurements(hex("0A A0 52 00 01 2E 00 00 EA 76")).single()
        assertTrue(!r.crcOk)
    }

    @Test
    fun parsesSessionStart() {
        // 2026-11-25 18:07:38, TZ +1h (4 × 15 min), no DST
        val s = CgmParser.parseSessionStart(hex("EA 07 0B 19 12 07 26 04 00 7A 87"))!!
        assertEquals(Instant.parse("2026-11-25T17:07:38Z").toEpochMilli(), s.epochMillis)
    }

    @Test
    fun parsesStatus() {
        val s = CgmParser.parseStatus(hex("28 2E 00 00 00 81 8E"))!!
        assertEquals(11816, s.timeOffsetMin)
        assertTrue(s.annunciation.isEmpty)
    }

    @Test
    fun decodesAnnunciationBits() {
        val s = SensorStatus(status = 0x02, calTemp = 0x00, warning = 0x05)
        assertEquals(
            listOf("Device battery low", "Below patient low level", "Below hypo level"),
            s.messages
        )
        assertTrue(!s.isSevere)
        assertTrue(SensorStatus(0x08, 0, 0).isSevere) // sensor malfunction
    }

    @Test
    fun parsesSessionRunTime() {
        assertEquals(360, CgmParser.parseSessionRunTimeHours(hex("68 01 00 00")))
    }

    @Test
    fun findsGaps() {
        assertEquals(
            listOf(Gap(afterOffset = 3, missingMin = 2), Gap(afterOffset = 7, missingMin = 1)),
            CgmParser.findGaps(listOf(1, 2, 3, 6, 7, 9))
        )
        assertTrue(CgmParser.findGaps(listOf(1, 2, 3)).isEmpty())
    }

    @Test
    fun sfloatHandlesExponent() {
        assertEquals(93.0, CgmParser.sfloat(0x005D), 0.0)
        assertEquals(9.3, CgmParser.sfloat(0xF05D), 1e-9) // exponent -1
    }
}

class TrendTest {
    private fun series(slopePerMin: Double) = (0 until 15).map { it to 5.0 + it * slopePerMin }

    @Test fun steady() = assertEquals(com.example.linxlogger.ble.Trend.STEADY, com.example.linxlogger.ble.Trend.from(series(0.0)))
    @Test fun risingSlow() = assertEquals(com.example.linxlogger.ble.Trend.RISING_SLOW, com.example.linxlogger.ble.Trend.from(series(0.08)))
    @Test fun fallingFast() = assertEquals(com.example.linxlogger.ble.Trend.FALLING_FAST, com.example.linxlogger.ble.Trend.from(series(-0.2)))
    @Test fun tooFewPoints() = assertEquals(com.example.linxlogger.ble.Trend.UNKNOWN, com.example.linxlogger.ble.Trend.from(series(0.0).take(3)))

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun sessionStartOfANotStartedSensorIsUnsetNotACrash() {
        val zeros = hex("00 00 00 00 00 00 00 00 00 72 18")   // new sensor before the Linx app starts it
        assertTrue(CgmParser.isSessionStartUnset(zeros))
        assertEquals(null, CgmParser.parseSessionStart(zeros))
        assertEquals(null, CgmParser.parseSessionStart(hex("EA 07 0D 20 19 3D 3D 04 00 00 00")))   // impossible date
        val started = CgmParser.parseSessionStart(hex("EA 07 0C 0A 13 10 2C 04 00 40 6D"))!!
        assertFalse(CgmParser.isSessionStartUnset(hex("EA 07 0C 0A 13 10 2C 04 00 40 6D")))
        assertEquals(java.time.ZonedDateTime.parse("2026-12-10T19:16:44+01:00").toInstant().toEpochMilli(), started.epochMillis)
    }
}
