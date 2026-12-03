package com.example.linxlogger.ble

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.pow

/** One decoded CGM Measurement record (Bluetooth SIG CGMS, characteristic 0x2AA7). */
data class CgmRecord(
    /** Minutes since session start — the record's unique, monotonically increasing key. */
    val timeOffsetMin: Int,
    val mgdl: Double,
    /** Sensor Status Annunciation bytes (status, cal/temp, warning), 0 if absent. */
    val status: Int,
    val calTemp: Int,
    val warning: Int,
    /** True if no E2E-CRC is present or it matched. */
    val crcOk: Boolean,
) {
    val mmol: Double get() = mgdl / MGDL_PER_MMOL

    /** Absolute time in epoch millis, given the session start. */
    fun epochMillis(session: SessionStart) = session.epochMillis + timeOffsetMin * 60_000L
}

/** CGM Session Start Time (0x2AAA): local date-time + time zone + DST offset. */
data class SessionStart(val epochMillis: Long)

const val MGDL_PER_MMOL = 18.0182

object CgmParser {

    // Flags (byte 1 of each record)
    private const val FLAG_TREND = 0x01
    private const val FLAG_QUALITY = 0x02
    private const val FLAG_WARNING = 0x20
    private const val FLAG_CAL_TEMP = 0x40
    private const val FLAG_STATUS = 0x80

    /**
     * Parse a 0x2AA7 notification. One notification can hold several records,
     * each starting with its own size byte. Records with a size that doesn't fit
     * are dropped.
     *
     * [hasCrc] — the Linx CGM advertises E2E-CRC (Feature bit 12), so each
     * record ends with a 2-byte CRC-CCITT (init 0xFFFF).
     */
    fun parseMeasurements(bytes: ByteArray, hasCrc: Boolean = true): List<CgmRecord> {
        val out = mutableListOf<CgmRecord>()
        var i = 0
        while (i < bytes.size) {
            val size = bytes.u8(i)
            if (size < 6 || i + size > bytes.size) break
            parseRecord(bytes.copyOfRange(i, i + size), hasCrc)?.let(out::add)
            i += size
        }
        return out
    }

    private fun parseRecord(r: ByteArray, hasCrc: Boolean): CgmRecord? {
        val flags = r.u8(1)
        val mgdl = sfloat(r.u16(2))
        val offset = r.u16(4)
        var p = 6
        // Field order per spec: status, cal/temp, warning, trend, quality, CRC
        val status = if (flags and FLAG_STATUS != 0) r.u8(p++) else 0
        val calTemp = if (flags and FLAG_CAL_TEMP != 0) r.u8(p++) else 0
        val warning = if (flags and FLAG_WARNING != 0) r.u8(p++) else 0
        if (flags and FLAG_TREND != 0) p += 2
        if (flags and FLAG_QUALITY != 0) p += 2
        val crcOk = if (hasCrc) {
            if (p + 2 > r.size) return null
            crcCcitt(r, 0, p) == r.u16(p)
        } else true
        if (mgdl.isNaN()) return null
        return CgmRecord(offset, mgdl, status, calTemp, warning, crcOk)
    }

    /** Parse 0x2AAA: year(u16) month day hour min sec, tz (s8, 15-min units), dst (u8 code). */
    fun parseSessionStart(b: ByteArray): SessionStart? {
        if (b.size < 9) return null
        val local = LocalDateTime.of(b.u16(0), b.u8(2), b.u8(3), b.u8(4), b.u8(5), b.u8(6))
        val tzQuarterHours = b[7].toInt() // signed
        val dstQuarterHours = when (b.u8(8)) {
            0 -> 0; 2 -> 2; 4 -> 4; 8 -> 8 // 0, +0.5h, +1h, +2h
            else -> 0
        }
        val offset = ZoneOffset.ofTotalSeconds((tzQuarterHours + dstQuarterHours) * 15 * 60)
        return SessionStart(ZonedDateTime.of(local, offset).toInstant().toEpochMilli())
    }

    /** Parse 0x2AA9 CGM Status: current time offset (minutes). */
    fun parseStatusTimeOffset(b: ByteArray): Int? = if (b.size >= 2) b.u16(0) else null

    /** IEEE-11073 16-bit SFLOAT: 4-bit signed exponent, 12-bit signed mantissa. */
    fun sfloat(raw: Int): Double {
        when (raw) {
            0x07FF, 0x0800, 0x07FE, 0x0802, 0x0801 -> return Double.NaN // NaN, NRes, ±INF, reserved
        }
        var mantissa = raw and 0x0FFF
        if (mantissa >= 0x0800) mantissa -= 0x1000
        var exponent = raw shr 12
        if (exponent >= 0x8) exponent -= 0x10
        return mantissa * 10.0.pow(exponent)
    }

    /** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF), as used by CGMS E2E-CRC. */
    fun crcCcitt(b: ByteArray, from: Int, len: Int): Int {
        var crc = 0xFFFF
        for (k in from until from + len) {
            crc = crc xor (b.u8(k) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF
                else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
}
