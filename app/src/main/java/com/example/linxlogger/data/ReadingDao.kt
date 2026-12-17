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

    /** Time of the newest stored reading (any session) — M17 "last seen". */
    @Query("SELECT MAX(epochMillis) FROM readings")
    suspend fun latestEpochMillis(): Long?

    /** The reading closest to [t] within [from]…[to] (notes: the glucose value at a note's time). */
    @Query("SELECT * FROM readings WHERE epochMillis BETWEEN :from AND :to ORDER BY ABS(epochMillis - :t) LIMIT 1")
    suspend fun nearest(t: Long, from: Long, to: Long): ReadingEntity?

    @Query("SELECT COUNT(*) FROM readings")
    fun observeCount(): Flow<Int>

    // ── upload state (M10b) ──────────────────────────────────────────────
    /** Oldest readings not uploaded yet. */
    @Query("SELECT * FROM readings WHERE uploadedAt IS NULL ORDER BY epochMillis LIMIT :limit")
    suspend fun pendingUpload(limit: Int): List<ReadingEntity>

    /** Readings of one session in an offset range (trend context for uploads). */
    @Query(
        """SELECT * FROM readings WHERE sessionStartMillis = :sessionStartMillis
           AND timeOffsetMin BETWEEN :fromOffset AND :toOffset ORDER BY timeOffsetMin"""
    )
    suspend fun sessionRange(sessionStartMillis: Long, fromOffset: Int, toOffset: Int): List<ReadingEntity>

    @Query(
        """UPDATE readings SET uploadedAt = :at
           WHERE sessionStartMillis = :sessionStartMillis AND timeOffsetMin IN (:offsets)"""
    )
    suspend fun markUploaded(sessionStartMillis: Long, offsets: List<Int>, at: Long): Int

    @Query("SELECT COUNT(*) FROM readings WHERE uploadedAt IS NULL")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT MIN(epochMillis) FROM readings WHERE uploadedAt IS NULL")
    fun observeOldestPending(): Flow<Long?>

    /** Upload everything again (new server) — the server de-duplicates. */
    @Query("UPDATE readings SET uploadedAt = NULL")
    suspend fun resetUploads(): Int
}
