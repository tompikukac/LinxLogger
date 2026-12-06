package com.example.linxlogger

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.data.RetentionJob
import com.example.linxlogger.data.TirCounts
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes

/**
 * 100 days of synthetic 1/min readings in an in-memory database (the app's real data is
 * untouched) → the last 90 days stay raw, the 10 days before become hourly rows with
 * time-in-range counts, severe readings excluded, and a second run is a no-op.
 */
@RunWith(AndroidJUnit4::class)
class RetentionJobTest {

    private lateinit var db: AppDatabase
    private val zone = ZoneId.of("Europe/Budapest")
    private val now = ZonedDateTime.of(2027, 1, 10, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val start = now - 100 * Retention.DAY_MS
    private val severeAt = start + 2 * Retention.DAY_MS + 30 * 60_000L

    /** 50 … 286 mg/dL within each hour — touches all five bands. */
    private fun mgdl(i: Int) = 50.0 + (i % 60) * 4

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
        ).build()
    }

    @After fun tearDown() = db.close()

    private suspend fun seed() {
        val minutes = ((now - start) / 60_000L).toInt()
        (0 until minutes).chunked(1440).forEach { chunk ->
            db.readingDao().insertAll(chunk.map { i ->
                val t = start + i * 60_000L
                val severe = t == severeAt
                ReadingEntity(
                    sessionStartMillis = start, timeOffsetMin = i, epochMillis = t,
                    mgdl = if (severe) 400.0 else mgdl(i),
                    status = if (severe) 0x08 else 0, calTemp = 0, warning = 0,
                    sensorMac = "DE:AD:BE:EF:00:01", receivedAtMillis = 0,
                )
            })
        }
    }

    @Test fun olderThan90DaysBecomesHourlyWithTimeInRange() = runTest(timeout = 10.minutes) {
        seed()
        val dao = db.retentionDao()
        assertEquals(100 * 1440, dao.rawCount())

        val result = RetentionJob(dao).run(now)

        // Raw: exactly the last 90 days (now is on a whole hour).
        assertEquals(90 * 1440, dao.rawCount())
        assertTrue(dao.oldestRaw()!! >= Retention.rawBoundary(now))
        // Hourly: the 10 days before.
        assertEquals(10 * 24, dao.hourlyCount())
        assertEquals(10 * 24, result.hoursRolledUp)

        val hours = dao.hourlyRows(start, Retention.rawBoundary(now))
        val fullHour = TirCounts.of((0 until 60).map { mgdl(it) / MGDL_PER_MMOL })
        assertTrue(fullHour.veryLow > 0 && fullHour.low > 0 && fullHour.inRange > 0 && fullHour.high > 0 && fullHour.veryHigh > 0)
        for (h in hours) {
            assertEquals(h.count, h.tir!!.total)          // every reading in exactly one band
            if (h.count == 60) assertEquals(fullHour, h.tir)
        }
        // Severe reading excluded: one fewer, and its 400 mg/dL isn't the max.
        val severeHour = hours.single { it.hourStartMillis == Retention.hourStart(severeAt) }
        assertEquals(59, severeHour.count)
        assertEquals(286.0, severeHour.maxMgdl, 0.0)

        // Idempotent: a second run changes nothing.
        assertEquals(0, RetentionJob(dao).run(now).hoursRolledUp)
        assertEquals(90 * 1440, dao.rawCount())
        assertEquals(10 * 24, dao.hourlyCount())
    }
}
