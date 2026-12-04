package com.example.linxlogger

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingDao
import com.example.linxlogger.data.ReadingEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on the device against an in-memory database — the app's real data is untouched. */
@RunWith(AndroidJUnit4::class)
class ReadingDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: ReadingDao

    private val s1 = 1_000_000_000_000L
    private val s2 = 2_000_000_000_000L

    private fun row(session: Long, offset: Int, mgdl: Double = 100.0) = ReadingEntity(
        sessionStartMillis = session, timeOffsetMin = offset, epochMillis = session + offset * 60_000L,
        mgdl = mgdl, status = 0, calTemp = 0, warning = 0, sensorMac = "DE:AD:BE:EF:00:01", receivedAtMillis = 0,
    )

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
        ).build()
        dao = db.readingDao()
    }

    @After fun tearDown() = db.close()

    @Test fun duplicatesAreIgnoredAndOriginalKept() = runTest {
        dao.insertAll(listOf(row(s1, 1, mgdl = 90.0), row(s1, 2)))
        dao.insertAll(listOf(row(s1, 2), row(s1, 1, mgdl = 999.0), row(s1, 3)))  // backfill overlap
        val rows = dao.observeSession(s1, 0).first()
        assertEquals(listOf(1, 2, 3), rows.map { it.timeOffsetMin })
        assertEquals(90.0, rows.first().mgdl, 0.0)  // first write wins
        assertEquals(3, dao.observeCount().first())
    }

    @Test fun maxOffsetIsPerSession() = runTest {
        assertNull(dao.maxOffset(s1))
        dao.insertAll(listOf(row(s1, 10), row(s1, 12), row(s2, 3)))
        assertEquals(12, dao.maxOffset(s1))
        assertEquals(3, dao.maxOffset(s2))
    }

    @Test fun observeSessionFiltersSessionAndWindowInOrder() = runTest {
        dao.insertAll(listOf(row(s1, 5), row(s1, 1), row(s1, 3), row(s2, 1)))
        val since = s1 + 2 * 60_000L
        assertEquals(listOf(3, 5), dao.observeSession(s1, since).first().map { it.timeOffsetMin })
    }

    @Test fun latestSessionIsTheOneWithTheNewestReading() = runTest {
        assertNull(dao.latestSessionStart())
        dao.insertAll(listOf(row(s1, 100), row(s2, 1)))
        assertEquals(s2, dao.latestSessionStart())
    }
}
