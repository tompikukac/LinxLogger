package com.example.linxlogger.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Version history (schemas exported to app/schemas/, committed):
 *  1 — readings (M8)
 * M9 adds the upload retry queue → bump the version and add a Migration; never
 * use fallbackToDestructiveMigration (it would delete the user's glucose history).
 */
@Database(entities = [ReadingEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {

    abstract fun readingDao(): ReadingDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "linxlogger.db")
                .build()
    }
}
