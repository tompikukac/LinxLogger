package com.example.linxlogger

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.data.RetentionJob
import com.example.linxlogger.upload.GlucoseUploader
import com.example.linxlogger.upload.SyncWorker
import com.example.linxlogger.upload.UploadItem
import com.example.linxlogger.upload.UploadResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId

/** Upload loop + retention guard against an in-memory DB and a fake server (no network). */
@RunWith(AndroidJUnit4::class)
class UploadSyncTest {

    private lateinit var db: AppDatabase
    private val session = 1_764_090_458_000L

    /** Fake server: records batches; fails with [failWith] from batch number [failFrom] on. */
    private class FakeServer(val failFrom: Int = Int.MAX_VALUE, val failWith: UploadResult = UploadResult.Unreachable("x")) :
        GlucoseUploader {
        val batches = mutableListOf<List<UploadItem>>()
        override suspend fun upload(readings: List<UploadItem>): UploadResult {
            if (batches.size >= failFrom) return failWith
            batches += readings
            return UploadResult.Success
        }
    }

    private fun row(offset: Int, status: Int = 0, epoch: Long = session + offset * 60_000L) = ReadingEntity(
        sessionStartMillis = session, timeOffsetMin = offset, epochMillis = epoch, mgdl = 100.0 + offset % 50,
        status = status, calTemp = 0, warning = 0, sensorMac = "DE:AD:BE:EF:00:01", receivedAtMillis = 0,
    )

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    }

    @After fun tearDown() = db.close()

    @Test fun uploadsEverythingInBatchesOldestFirst() = runTest {
        val dao = db.readingDao()
        dao.insertAll((0 until 1234).map { row(it) })
        val server = FakeServer()
        assertEquals(UploadResult.Success, SyncWorker.sync(dao, server))
        assertEquals(listOf(500, 500, 234), server.batches.map { it.size })
        assertEquals(session, server.batches.first().first().epochMillis)                 // oldest first
        assertEquals(0, dao.observePendingCount().first())
        // Nothing new ⇒ nothing sent.
        assertEquals(UploadResult.Success, SyncWorker.sync(dao, server))
        assertEquals(3, server.batches.size)
    }

    @Test fun unreachableKeepsTheRestWaitingAndResumes() = runTest {
        val dao = db.readingDao()
        dao.insertAll((0 until 1200).map { row(it) })
        val away = FakeServer(failFrom = 1)
        assertTrue(SyncWorker.sync(dao, away) is UploadResult.Unreachable)
        assertEquals(700, dao.observePendingCount().first())                             // only batch 1 marked
        val home = FakeServer()
        assertEquals(UploadResult.Success, SyncWorker.sync(dao, home))
        assertEquals(listOf(500, 200), home.batches.map { it.size })                     // continues, no repeats
        assertEquals(500, home.batches.first().first().epochMillis.let { (it - session) / 60_000L }.toInt())
    }

    @Test fun permanentErrorStopsWithoutMarking() = runTest {
        val dao = db.readingDao()
        dao.insertAll((0 until 10).map { row(it) })
        assertTrue(SyncWorker.sync(dao, FakeServer(0, UploadResult.PermanentError("401"))) is UploadResult.PermanentError)
        assertEquals(10, dao.observePendingCount().first())
    }

    @Test fun severeReadingsAreSkippedAndNotRetried() = runTest {
        val dao = db.readingDao()
        dao.insertAll(listOf(row(1), row(2, status = 0x08), row(3)))
        val server = FakeServer()
        SyncWorker.sync(dao, server)
        assertEquals(2, server.batches.single().size)
        assertEquals(0, dao.observePendingCount().first())
        SyncWorker.sync(dao, server)
        assertEquals(1, server.batches.size)
    }

    @Test fun resetUploadsMakesEverythingWaitAgain() = runTest {
        val dao = db.readingDao()
        dao.insertAll((0 until 5).map { row(it) })
        SyncWorker.sync(dao, FakeServer())
        dao.resetUploads()
        assertEquals(5, dao.observePendingCount().first())
    }

    @Test fun retentionKeepsWaitingReadingsRawUntilUploaded() = runTest {
        val zone = ZoneId.of("UTC")
        val now = 1_800_000_000_000L - 1_800_000_000_000L % Retention.HOUR_MS
        val dao = db.readingDao()
        // 2 hours of readings 20 days old; the first hour uploaded, the second still waiting.
        val start = now - 20 * Retention.DAY_MS
        dao.insertAll((0 until 120).map { row(it, epoch = start + it * 60_000L) })
        dao.markUploaded(session, (0 until 60).toList(), now)

        val r = RetentionJob(db.retentionDao(), zone, keepUnuploaded = true).run(now)
        assertEquals(1, r.hoursRolledUp)
        assertEquals(60, db.retentionDao().rawCount())          // the waiting hour stays raw

        // Once uploaded, the next run rolls it up too.
        dao.markUploaded(session, (60 until 120).toList(), now)
        assertEquals(1, RetentionJob(db.retentionDao(), zone, keepUnuploaded = true).run(now).hoursRolledUp)
        assertEquals(0, db.retentionDao().rawCount())
    }

    @Test fun retentionIgnoresUploadStateWhenUploadIsOff() = runTest {
        val now = 1_800_000_000_000L - 1_800_000_000_000L % Retention.HOUR_MS
        val start = now - 20 * Retention.DAY_MS
        db.readingDao().insertAll((0 until 60).map { row(it, epoch = start + it * 60_000L) })
        RetentionJob(db.retentionDao(), ZoneId.of("UTC"), keepUnuploaded = false).run(now)
        assertEquals(0, db.retentionDao().rawCount())
    }
}
