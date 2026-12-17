package com.example.linxlogger.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version history (schemas exported to app/schemas/, committed):
 *  1 — readings (M8)
 *  2 — readings_hourly + readings_daily (M9 retention)
 *  3 — readings.uploadedAt + index (M10b upload state; existing rows = waiting)
 *  4 — readings_hourly/readings_daily.sumSqMgdl (Σ mg/dL² for SD/CV; existing aggregates = NULL = unknown)
 *  5 — readings_hourly + 5 time-in-range counts (NULL = unknown); readings_daily dropped (raw kept
 *      90 days, then hourly forever — 2026-12-06; no daily row existed anywhere yet)
 *  6 — notes (2026-12-17: time + text, category column unused yet; kept forever, not touched by retention)
 *  7 — notes.bgMgdl (2026-12-17: meter value of a "BG check" note; NULL = none)
 * Every version bump needs a Migration (+ a MigrationTestHelper test); never use
 * fallbackToDestructiveMigration (it would delete the user's glucose history).
 */
@Database(
    entities = [ReadingEntity::class, HourlyEntity::class, NoteEntity::class],
    version = 7,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun readingDao(): ReadingDao
    abstract fun retentionDao(): RetentionDao
    abstract fun noteDao(): NoteDao

    companion object {
        const val NAME = "linxlogger.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_HOURLY)
                db.execSQL(SQL_DAILY)
                db.execSQL(SQL_DAILY_INDEX)
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `readings` ADD COLUMN `uploadedAt` INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_readings_uploadedAt` ON `readings` (`uploadedAt`)")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `readings_hourly` ADD COLUMN `sumSqMgdl` REAL")
                db.execSQL("ALTER TABLE `readings_daily` ADD COLUMN `sumSqMgdl` REAL")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (c in listOf("veryLowCount", "lowCount", "inRangeCount", "highCount", "veryHighCount")) {
                    db.execSQL("ALTER TABLE `readings_hourly` ADD COLUMN `$c` INTEGER")
                }
                // Daily rows only ever came from hourly rows > 60 days old — none existed yet.
                db.execSQL("DROP TABLE IF EXISTS `readings_daily`")
            }
        }
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_NOTES)
                db.execSQL(SQL_NOTES_INDEX_TIME)
                db.execSQL(SQL_NOTES_INDEX_UPLOAD)
            }
        }
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `bgMgdl` REAL")
            }
        }
        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

        @Volatile private var instance: AppDatabase? = null

        /** One instance per process (shared by the controller and the retention worker). */
        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
                .also { instance = it }
        }

        // Copied from app/schemas/…/2.json — must match Room's expectations exactly.
        private const val SQL_HOURLY = "CREATE TABLE IF NOT EXISTS `readings_hourly` (`hourStartMillis` INTEGER NOT NULL, `avgMgdl` REAL NOT NULL, `minMgdl` REAL NOT NULL, `maxMgdl` REAL NOT NULL, `count` INTEGER NOT NULL, `sensorMac` TEXT NOT NULL, PRIMARY KEY(`hourStartMillis`))"
        private const val SQL_DAILY = "CREATE TABLE IF NOT EXISTS `readings_daily` (`localDate` TEXT NOT NULL, `dayStartMillis` INTEGER NOT NULL, `avgMgdl` REAL NOT NULL, `minMgdl` REAL NOT NULL, `maxMgdl` REAL NOT NULL, `count` INTEGER NOT NULL, `sensorMac` TEXT NOT NULL, PRIMARY KEY(`localDate`))"
        private const val SQL_DAILY_INDEX = "CREATE INDEX IF NOT EXISTS `index_readings_daily_dayStartMillis` ON `readings_daily` (`dayStartMillis`)"
        // Copied from app/schemas/…/6.json.
        private const val SQL_NOTES = "CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `epochMillis` INTEGER NOT NULL, `text` TEXT NOT NULL, `category` TEXT, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `uploadedAt` INTEGER, `serverEpochMillis` INTEGER)"
        private const val SQL_NOTES_INDEX_TIME = "CREATE INDEX IF NOT EXISTS `index_notes_epochMillis` ON `notes` (`epochMillis`)"
        private const val SQL_NOTES_INDEX_UPLOAD = "CREATE INDEX IF NOT EXISTS `index_notes_uploadedAt` ON `notes` (`uploadedAt`)"
    }
}
