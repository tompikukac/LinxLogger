package com.example.linxlogger

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.linxlogger.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on the device against a throw-away test database — the app's real data is untouched. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun v1ToV2KeepsReadingsAndAddsAggregateTables() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                """INSERT INTO readings (sessionStartMillis, timeOffsetMin, epochMillis, mgdl, status, calTemp, warning, sensorMac, receivedAtMillis)
                   VALUES (1000, 5, 301000, 92.0, 0, 0, 32, 'DE:AD:BE:EF:00:01', 0)"""
            )
            close()
        }
        // Validates the resulting schema against app/schemas/…/2.json.
        val db = helper.runMigrationsAndValidate(dbName, 2, true, *AppDatabase.MIGRATIONS)

        db.query("SELECT mgdl, warning FROM readings WHERE timeOffsetMin = 5").use {
            it.moveToFirst()
            assertEquals(92.0, it.getDouble(0), 0.0)
            assertEquals(32, it.getInt(1))
        }
        db.query("SELECT COUNT(*) FROM readings_hourly").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.query("SELECT COUNT(*) FROM readings_daily").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }

    @Test fun v2ToV3AddsUploadStateAndExistingReadingsWait() {
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                """INSERT INTO readings (sessionStartMillis, timeOffsetMin, epochMillis, mgdl, status, calTemp, warning, sensorMac, receivedAtMillis)
                   VALUES (1000, 7, 421000, 88.0, 0, 0, 0, 'DE:AD:BE:EF:00:01', 0)"""
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 3, true, *AppDatabase.MIGRATIONS)
        db.query("SELECT mgdl, uploadedAt IS NULL FROM readings WHERE timeOffsetMin = 7").use {
            it.moveToFirst()
            assertEquals(88.0, it.getDouble(0), 0.0)
            assertEquals(1, it.getInt(1))   // existing readings are waiting for upload
        }
    }

    @Test fun v1ToV3InOneGo() {
        helper.createDatabase(dbName, 1).close()
        helper.runMigrationsAndValidate(dbName, 3, true, *AppDatabase.MIGRATIONS).close()
    }

    @Test fun v3ToV4AddsSumOfSquaresAndOldAggregatesAreUnknown() {
        helper.createDatabase(dbName, 3).apply {
            execSQL("INSERT INTO readings_hourly (hourStartMillis, avgMgdl, minMgdl, maxMgdl, count, sensorMac) VALUES (3600000, 100.0, 90.0, 110.0, 60, 'DE:AD:BE:EF:00:01')")
            execSQL("INSERT INTO readings_daily (localDate, dayStartMillis, avgMgdl, minMgdl, maxMgdl, count, sensorMac) VALUES ('2026-01-01', 0, 100.0, 80.0, 120.0, 1440, 'DE:AD:BE:EF:00:01')")
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 4, true, *AppDatabase.MIGRATIONS)
        db.query("SELECT avgMgdl, sumSqMgdl IS NULL FROM readings_hourly").use {
            it.moveToFirst(); assertEquals(100.0, it.getDouble(0), 0.0); assertEquals(1, it.getInt(1))
        }
        db.query("SELECT count, sumSqMgdl IS NULL FROM readings_daily").use {
            it.moveToFirst(); assertEquals(1440, it.getInt(0)); assertEquals(1, it.getInt(1))
        }
    }

    @Test fun v1ToV4InOneGo() {
        helper.createDatabase(dbName, 1).close()
        helper.runMigrationsAndValidate(dbName, 4, true, *AppDatabase.MIGRATIONS).close()
    }

    @Test fun v4ToV5AddsTirCountsAndDropsDaily() {
        helper.createDatabase(dbName, 4).apply {
            execSQL("INSERT INTO readings_hourly (hourStartMillis, avgMgdl, minMgdl, maxMgdl, count, sensorMac, sumSqMgdl) VALUES (3600000, 100.0, 90.0, 110.0, 60, 'DE:AD:BE:EF:00:01', 600000.0)")
            execSQL(
                """INSERT INTO readings (sessionStartMillis, timeOffsetMin, epochMillis, mgdl, status, calTemp, warning, sensorMac, receivedAtMillis)
                   VALUES (1000, 9, 541000, 95.0, 0, 0, 0, 'DE:AD:BE:EF:00:01', 0)"""
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 5, true, *AppDatabase.MIGRATIONS)
        db.query("SELECT avgMgdl, sumSqMgdl, inRangeCount IS NULL, veryLowCount IS NULL FROM readings_hourly").use {
            it.moveToFirst()
            assertEquals(100.0, it.getDouble(0), 0.0); assertEquals(600000.0, it.getDouble(1), 0.0)
            assertEquals(1, it.getInt(2)); assertEquals(1, it.getInt(3))   // older rows: unknown
        }
        db.query("SELECT mgdl FROM readings WHERE timeOffsetMin = 9").use { it.moveToFirst(); assertEquals(95.0, it.getDouble(0), 0.0) }
        db.query("SELECT COUNT(*) FROM sqlite_master WHERE name = 'readings_daily'").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }

    @Test fun v1ToV5InOneGo() {
        helper.createDatabase(dbName, 1).close()
        helper.runMigrationsAndValidate(dbName, 5, true, *AppDatabase.MIGRATIONS).close()
    }

    @Test fun v5ToV6AddsAnEmptyNotesTableAndKeepsReadings() {
        helper.createDatabase(dbName, 5).apply {
            execSQL(
                """INSERT INTO readings (sessionStartMillis, timeOffsetMin, epochMillis, mgdl, status, calTemp, warning, sensorMac, receivedAtMillis, uploadedAt)
                   VALUES (1000, 7, 421000, 88.0, 0, 0, 0, 'DE:AD:BE:EF:00:01', 0, 5)"""
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 6, true, *AppDatabase.MIGRATIONS)
        db.query("SELECT mgdl, uploadedAt FROM readings").use {
            it.moveToFirst(); assertEquals(88.0, it.getDouble(0), 0.0); assertEquals(5, it.getInt(1))
        }
        db.query("SELECT COUNT(*) FROM notes").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.execSQL("INSERT INTO notes (epochMillis, text, createdAtMillis, updatedAtMillis, deleted) VALUES (421000, 'Pizza', 1, 1, 0)")
        db.query("SELECT text, category IS NULL, uploadedAt IS NULL FROM notes").use {
            it.moveToFirst(); assertEquals("Pizza", it.getString(0)); assertEquals(1, it.getInt(1)); assertEquals(1, it.getInt(2))
        }
    }

    @Test fun v1ToV6InOneGo() {
        helper.createDatabase(dbName, 1).close()
        helper.runMigrationsAndValidate(dbName, 6, true, *AppDatabase.MIGRATIONS).close()
    }

    @Test fun v6ToV7AddsTheMeterValueAndKeepsNotes() {
        helper.createDatabase(dbName, 6).apply {
            execSQL("INSERT INTO notes (epochMillis, text, category, createdAtMillis, updatedAtMillis, deleted, uploadedAt) VALUES (421000, 'Pizza', NULL, 1, 1, 0, 9)")
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 7, true, *AppDatabase.MIGRATIONS)
        db.query("SELECT text, bgMgdl IS NULL, uploadedAt FROM notes").use {
            it.moveToFirst(); assertEquals("Pizza", it.getString(0)); assertEquals(1, it.getInt(1)); assertEquals(9, it.getInt(2))
        }
    }

    @Test fun v1ToV7InOneGo() {
        helper.createDatabase(dbName, 1).close()
        helper.runMigrationsAndValidate(dbName, 7, true, *AppDatabase.MIGRATIONS).close()
    }
}
