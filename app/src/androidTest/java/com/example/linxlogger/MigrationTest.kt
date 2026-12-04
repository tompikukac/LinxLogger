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
}
