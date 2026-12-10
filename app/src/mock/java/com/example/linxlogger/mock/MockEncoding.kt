package com.example.linxlogger.mock

import com.example.linxlogger.ble.CgmParser
import java.time.Instant
import java.time.ZoneId

/**
 * Bytes exactly as the Linx CGM sends them (CLAUDE.md "Protocol Reference"), so the mock goes
 * through the real parser and CRC check. Little-endian, every value ends with a CRC-16/CCITT-FALSE.
 */
object MockEncoding {
    private const val FLAG_WARNING = 0x20
    private const val FLAG_CAL_TEMP = 0x40
    private const val FLAG_STATUS = 0x80

    /** One 0x2AA7 record: size, flags, SFLOAT mg/dL, offset, status [, cal/temp], warning, CRC. */
    fun record(r: MockRecord, corruptCrc: Boolean = false): ByteArray {
        val body = mutableListOf(0, FLAG_STATUS or FLAG_WARNING or (if (r.calTemp != 0) FLAG_CAL_TEMP else 0))
        body += le16(r.mgdl and 0x0FFF)          // SFLOAT, exponent 0
        body += le16(r.offset)
        body += r.status
        if (r.calTemp != 0) body += r.calTemp
        body += r.warning
        body[0] = body.size + 2
        return withCrc(body, corruptCrc)
    }

    /** 0x2AAA: local date-time, time zone (15-min units) and DST code of [epochMillis]. */
    fun sessionStart(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): ByteArray {
        val instant = Instant.ofEpochMilli(epochMillis)
        val t = instant.atZone(zone).toLocalDateTime()
        val rules = zone.rules
        val std = rules.getStandardOffset(instant).totalSeconds
        val dst = rules.getOffset(instant).totalSeconds - std
        val dstCode = when (dst) { 1800 -> 2; 3600 -> 4; 7200 -> 8; else -> 0 }
        val body = le16(t.year) + listOf(t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second, (std / 900) and 0xFF, dstCode)
        return withCrc(body.toMutableList())
    }

    /** 0x2AA9: current offset, status / cal-temp / warning octets. */
    fun status(offset: Int, status: Int, calTemp: Int = 0, warning: Int = 0): ByteArray =
        withCrc((le16(offset) + listOf(status, calTemp, warning)).toMutableList())

    /** 0x2AAB: run time in hours. */
    fun runTime(hours: Int): ByteArray = withCrc(le16(hours).toMutableList())

    /** RACP "response code": 06 00 <request op> <code>. */
    fun racpResponse(requestOp: Int, code: Int) = byteArrayOf(0x06, 0x00, requestOp.toByte(), code.toByte())

    /** RACP "number of stored records": 05 00 <u16>. */
    fun racpCount(count: Int) = byteArrayOf(0x05, 0x00, (count and 0xFF).toByte(), (count shr 8 and 0xFF).toByte())

    private fun le16(v: Int) = listOf(v and 0xFF, v shr 8 and 0xFF)

    private fun withCrc(body: MutableList<Int>, corrupt: Boolean = false): ByteArray {
        val bytes = body.map { it.toByte() }.toByteArray()
        var crc = CgmParser.crcCcitt(bytes, 0, bytes.size)
        if (corrupt) crc = crc xor 0x0101
        return bytes + byteArrayOf((crc and 0xFF).toByte(), (crc shr 8 and 0xFF).toByte())
    }
}
