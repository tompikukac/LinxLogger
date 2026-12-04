package com.example.linxlogger

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.linxlogger.data.AppDatabase
import com.example.linxlogger.data.ReadingEntity
import com.example.linxlogger.data.Retention
import com.example.linxlogger.data.RetentionJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes

/**
 * 90 days of synthetic 1/min readings in an in-memory database (the app's real data is
 * untouched) → expected row counts per tier, no raw row older than the boundary,
 * a DST day with 25 h, severe readings excluded, and a second run is a no-op.
 */
@RunWith(AndroidJUnit4::class)
class RetentionJobTest {

    private lateinit var db: AppDatabase
    private val zone = ZoneId.of("Europe/Budapest")
    private val now = ZonedDateTime.of(2027, 1, 10, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val start = now - 90 * Retention.DAY_MS
    private val severeAt = ZonedDateTime.of(2026, 10, 20, 8, 30, 0, 0, zone).toInstant().toEpochMilli()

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
                    mgdl = if (severe) 400.0 else 100.0 + (i % 60),
                    status = if (severe) 0x08 else 0, calTemp = 0, warning = 0,
                    sensorMac = "DE:AD:BE:EF:00:01", receivedAtMillis = 0,
                )
            })
        }
    }

    @Test fun ninetyDaysEndUpInTheRightTiers() = runTest(timeout = 10.minutes) {
        seed()
        val dao = db.retentionDao()
        assertEquals(90 * 1440, dao.rawCount())

        val result = RetentionJob(dao, zone).run(now)

        val rawBoundary = Retention.rawBoundary(now)
        val hourlyBoundary = Retention.hourlyBoundary(now, zone)
        // Raw: exactly the last 14 days (now is on a whole hour).
        assertEquals(14 * 1440, dao.rawCount())
        assertTrue(dao.oldestRaw()!! >= rawBoundary)
        // Hourly: every hour from the local midnight 60 days ago up to the raw boundary.
        assertEquals(((rawBoundary - hourlyBoundary) / Retention.HOUR_MS).toInt(), dao.hourlyCount())
        assertEquals(46 * 24 + 12, dao.hourlyCount())
        // Daily: 12 Oct (partial) … 10 Nov = 30 local days.
        assertEquals(30, dao.dailyCount())
        assertEquals(result.daysRolledUp, dao.dailyCount())

        // DST fall-back day: 25 h of readings in one row.
        val dst = dao.daily(LocalDate.of(2026, 10, 25).toString())!!
        assertEquals(25 * 60, dst.count)
        assertEquals(129.5, dst.avgMgdl, 1e-9)  // 100…159 per hour
        // Severe reading excluded: one fewer, and its 400 mg/dL isn't the max.
        val severeDay = dao.daily(LocalDate.of(2026, 10, 20).toString())!!
        assertEquals(1439, severeDay.count)
        assertEquals(159.0, severeDay.maxMgdl, 0.0)
        // First (partial) day: 90 × 24 h before 12:00 CET is 13:00 CEST (the 25 Oct DST
        // change lies in between), so 12 Oct has 11 h of readings.
        assertEquals(11 * 60, dao.daily(LocalDate.of(2026, 10, 12).toString())!!.count)
        // A full hourly row.
        assertEquals(60, dao.hourlyRows(hourlyBoundary, hourlyBoundary + Retention.HOUR_MS).single().count)

        // Idempotent: a second run changes nothing.
        val again = RetentionJob(dao, zone).run(now)
        assertEquals(0, again.hoursRolledUp + again.daysRolledUp)
        assertEquals(14 * 1440, dao.rawCount())
        assertEquals(30, dao.dailyCount())
    }
}
