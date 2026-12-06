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
 * Every version bump needs a Migration (+ a MigrationTestHelper test); never use
 * fallbackToDestructiveMigration (it would delete the user's glucose history).
 */
@Database(
    entities = [ReadingEntity::class, HourlyEntity::class, DailyEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun readingDao(): ReadingDao
    abstract fun retentionDao(): RetentionDao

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
        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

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
    }
}
