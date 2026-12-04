package com.example.linxlogger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadingDao {

    /** Records are immutable — an existing (session, offset) row is kept as is. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(readings: List<ReadingEntity>): List<Long>

    /** Readings of one session newer than [sinceMillis], oldest first (for UI/notification). */
    @Query(
        """SELECT * FROM readings
           WHERE sessionStartMillis = :sessionStartMillis AND epochMillis >= :sinceMillis
           ORDER BY timeOffsetMin"""
    )
    fun observeSession(sessionStartMillis: Long, sinceMillis: Long): Flow<List<ReadingEntity>>

    /** Newest stored offset of a session — where the next backfill resumes. */
    @Query("SELECT MAX(timeOffsetMin) FROM readings WHERE sessionStartMillis = :sessionStartMillis")
    suspend fun maxOffset(sessionStartMillis: Long): Int?

    /** Session of the newest reading we have (to show history before the sensor reconnects). */
    @Query("SELECT sessionStartMillis FROM readings ORDER BY epochMillis DESC LIMIT 1")
    suspend fun latestSessionStart(): Long?

    @Query("SELECT COUNT(*) FROM readings")
    fun observeCount(): Flow<Int>
}
