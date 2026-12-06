package com.example.linxlogger

import com.example.linxlogger.ble.Racp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RacpTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun reportFromOffsetIsLittleEndian() {
        // 01 03 01 <u16 LE> — the request documented in CLAUDE.md
        assertArrayEquals(bytes(0x01, 0x03, 0x01, 0x01, 0x2E), Racp.reportFrom(11_777))
        assertArrayEquals(bytes(0x01, 0x03, 0x01, 0x00, 0x00), Racp.reportFrom(0))
        assertArrayEquals(bytes(0x01, 0x03, 0x01, 0xFF, 0xFF), Racp.reportFrom(65_535))
    }

    @Test fun responseCodes() {
        assertEquals(Racp.CODE_SUCCESS, Racp.responseCode(bytes(0x06, 0x00, 0x01, 0x01)))
        assertEquals(Racp.CODE_NO_RECORDS, Racp.responseCode(bytes(0x06, 0x00, 0x01, 0x06)))
        assertNull(Racp.responseCode(bytes(0x05, 0x00, 0x28, 0x2E)))   // count response
        assertNull(Racp.responseCode(bytes(0x06, 0x00, 0x01)))         // short
        assertNull(Racp.responseCode(ByteArray(0)))
    }

    @Test fun describe() {
        assertEquals("response to op 0x01 → success", Racp.describe(bytes(0x06, 0x00, 0x01, 0x01)))
        assertEquals("response to op 0x01 → no new records", Racp.describe(bytes(0x06, 0x00, 0x01, 0x06)))
        assertEquals("11816 stored records", Racp.describe(bytes(0x05, 0x00, 0x28, 0x2E)))
        assertEquals("empty", Racp.describe(ByteArray(0)))
        assertEquals("op 0x07: 07 01", Racp.describe(bytes(0x07, 0x01)))
    }
}
