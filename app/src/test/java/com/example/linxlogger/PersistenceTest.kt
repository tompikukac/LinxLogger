package com.example.linxlogger

import com.example.linxlogger.ble.Backfill
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.SessionStart
import com.example.linxlogger.data.ReadingEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class PersistenceTest {

    @Test fun firstConnectBackfillsThreeHours() =
        assertEquals(12_000 - 179, Backfill.from(lastKnownOffset = null, currentOffset = 12_000))

    @Test fun firstConnectEarlyInSessionStartsAtZero() =
        assertEquals(0, Backfill.from(lastKnownOffset = null, currentOffset = 30))

    @Test fun resumesRightAfterStoredRecord() =
        assertEquals(11_501, Backfill.from(lastKnownOffset = 11_500, currentOffset = 12_000))

    @Test fun longGapIsCappedAt24Hours() =
        assertEquals(12_000 - 1439, Backfill.from(lastKnownOffset = 5_000, currentOffset = 12_000))

    @Test fun unknownCurrentOffsetStillResumes() =
        assertEquals(101, Backfill.from(lastKnownOffset = 100, currentOffset = null))

    @Test fun entityRoundTrip() {
        val session = SessionStart(1_764_090_458_000L)
        val record = CgmRecord(timeOffsetMin = 11_777, mgdl = 82.0, status = 0, calTemp = 0, warning = 0x20, crcOk = true)
        val e = ReadingEntity.from(record, session, "DE:AD:BE:EF:00:01", receivedAtMillis = 42L)
        assertEquals(session.epochMillis, e.sessionStartMillis)
        assertEquals(session.epochMillis + 11_777 * 60_000L, e.epochMillis)
        val back = e.toReading()
        assertEquals(record, back.record)
        assertEquals(e.epochMillis, back.epochMillis)
    }
}
