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

    // ── hourly → daily ───────────────────────────────────────────────────
    @Query("SELECT MIN(hourStartMillis) FROM readings_hourly WHERE hourStartMillis < :before")
    abstract suspend fun oldestHourlyBefore(before: Long): Long?

    @Query("SELECT * FROM readings_hourly WHERE hourStartMillis >= :from AND hourStartMillis < :to")
    abstract suspend fun hourlyRows(from: Long, to: Long): List<HourlyEntity>

    @Query("DELETE FROM readings_hourly WHERE hourStartMillis >= :from AND hourStartMillis < :to")
    abstract suspend fun deleteHourly(from: Long, to: Long): Int

    @Query("SELECT * FROM readings_daily WHERE localDate = :localDate")
    abstract suspend fun daily(localDate: String): DailyEntity?

    @Upsert abstract suspend fun upsertDaily(row: DailyEntity)

    /** One local day [dayStart, dayEnd): weighted merge of its hours, then delete them — atomically. */
    @Transaction
    open suspend fun rollUpDay(localDate: String, dayStart: Long, dayEnd: Long): Int {
        val agg = Retention.combine(hourlyRows(dayStart, dayEnd).map { it.toAggregate() })
        if (agg != null) {
            val merged = daily(localDate)?.toAggregate()?.merge(agg) ?: agg
            upsertDaily(DailyEntity.from(localDate, dayStart, merged))
        }
        return deleteHourly(dayStart, dayEnd)
    }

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

    /** Daily aggregates with a known Σ² (written since DB v4). */
    @Query(
        "SELECT dayStartMillis AS startMillis, count AS n, avgMgdl * count AS sum, sumSqMgdl AS sumSq " +
            "FROM readings_daily WHERE sumSqMgdl IS NOT NULL AND dayStartMillis >= :from AND dayStartMillis < :to"
    )
    abstract suspend fun dailyMoments(from: Long, to: Long): List<MomentRow>

    // ── stats ────────────────────────────────────────────────────────────
    @Query("SELECT COUNT(*) FROM readings_hourly") abstract fun observeHourlyCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM readings_daily") abstract fun observeDailyCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM readings_hourly") abstract suspend fun hourlyCount(): Int
    @Query("SELECT COUNT(*) FROM readings_daily") abstract suspend fun dailyCount(): Int
    @Query("SELECT COUNT(*) FROM readings") abstract suspend fun rawCount(): Int
    @Query("SELECT MIN(epochMillis) FROM readings") abstract suspend fun oldestRaw(): Long?
}

/** count / Σ mg/dL / Σ mg/dL² of one bucket (hour or local day) starting at [startMillis]. */
data class MomentRow(val startMillis: Long, val n: Int, val sum: Double, val sumSq: Double)
