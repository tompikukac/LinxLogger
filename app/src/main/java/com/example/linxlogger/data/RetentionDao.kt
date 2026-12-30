package com.example.linxlogger.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class RetentionDao {

    // ── raw → hourly ─────────────────────────────────────────────────────
    /** Oldest raw reading in [from, before) — the job walks forward with [from]. */
    @Query("SELECT MIN(epochMillis) FROM readings WHERE epochMillis >= :from AND epochMillis < :before")
    abstract suspend fun oldestRawBetween(from: Long, before: Long): Long?

    /** Readings in [from, to) not uploaded yet (M10b upload guard). */
    @Query("SELECT COUNT(*) FROM readings WHERE uploadedAt IS NULL AND epochMillis >= :from AND epochMillis < :to")
    abstract suspend fun pendingUploadCount(from: Long, to: Long): Int

    @Query("SELECT epochMillis, mgdl, status, sensorMac FROM readings WHERE epochMillis >= :from AND epochMillis < :to")
    abstract suspend fun rawPoints(from: Long, to: Long): List<RawPoint>

    @Query("DELETE FROM readings WHERE epochMillis >= :from AND epochMillis < :to")
    abstract suspend fun deleteRaw(from: Long, to: Long): Int

    @Query("SELECT * FROM readings_hourly WHERE hourStartMillis = :hourStart")
    abstract suspend fun hourly(hourStart: Long): HourlyEntity?

    @Upsert abstract suspend fun upsertHourly(row: HourlyEntity)

    /** One hour bucket: write (merge into an existing row), then delete its raw rows — atomically. */
    @Transaction
    open suspend fun rollUpHour(hourStart: Long): Int {
        val end = hourStart + Retention.HOUR_MS
        val agg = Retention.aggregate(rawPoints(hourStart, end))
        if (agg != null) {
            val merged = hourly(hourStart)?.toAggregate()?.merge(agg) ?: agg
            upsertHourly(HourlyEntity.from(hourStart, merged))
        }
        return deleteRaw(hourStart, end)
    }

    @Query("SELECT * FROM readings_hourly WHERE hourStartMillis >= :from AND hourStartMillis < :to")
    abstract suspend fun hourlyRows(from: Long, to: Long): List<HourlyEntity>

    // ── variability (SD / CV) ────────────────────────────────────────────
    /** Raw readings per UTC hour as count / Σ / Σ² (severe readings left out). */
    @Query(
        "SELECT (epochMillis / 3600000) * 3600000 AS startMillis, COUNT(*) AS n, SUM(mgdl) AS sum, SUM(mgdl * mgdl) AS sumSq " +
            "FROM readings WHERE epochMillis >= :from AND epochMillis < :to AND (status & :severeMask) = 0 " +
            "GROUP BY epochMillis / 3600000"
    )
    abstract suspend fun rawHourMoments(from: Long, to: Long, severeMask: Int): List<MomentRow>

    /** Hourly aggregates with a known Σ² (written since DB v4). */
    @Query(
        "SELECT hourStartMillis AS startMillis, count AS n, avgMgdl * count AS sum, sumSqMgdl AS sumSq " +
            "FROM readings_hourly WHERE sumSqMgdl IS NOT NULL AND hourStartMillis >= :from AND hourStartMillis < :to"
    )
    abstract suspend fun hourlyMoments(from: Long, to: Long): List<MomentRow>

    // ── stats ────────────────────────────────────────────────────────────
    @Query("SELECT COUNT(*) FROM readings_hourly") abstract fun observeHourlyCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM readings_hourly") abstract suspend fun hourlyCount(): Int
    @Query("SELECT COUNT(*) FROM readings") abstract suspend fun rawCount(): Int
    @Query("SELECT MIN(epochMillis) FROM readings") abstract suspend fun oldestRaw(): Long?
    @Query("SELECT MIN(hourStartMillis) FROM readings_hourly") abstract suspend fun oldestHourly(): Long?

    // ── chart beyond the in-memory 14 days (2026-12-30) ──────────────────
    /** Raw readings in [from, to) averaged per [bucketMs] (mean time, lowest, mean, highest, count), oldest first. */
    @Query(
        "SELECT AVG(epochMillis) AS t, MIN(mgdl) AS minMgdl, AVG(mgdl) AS avgMgdl, MAX(mgdl) AS maxMgdl, COUNT(*) AS n " +
            "FROM readings WHERE epochMillis >= :from AND epochMillis < :to GROUP BY epochMillis / :bucketMs ORDER BY t"
    )
    abstract suspend fun rawBuckets(from: Long, to: Long, bucketMs: Long): List<BucketRow>
}

/** Readings of one chart bucket: mean time [t], lowest / mean / highest mg/dL, how many. */
data class BucketRow(val t: Double, val minMgdl: Double, val avgMgdl: Double, val maxMgdl: Double, val n: Int)

/** count / Σ mg/dL / Σ mg/dL² of one hour starting at [startMillis]. */
data class MomentRow(val startMillis: Long, val n: Int, val sum: Double, val sumSq: Double)
