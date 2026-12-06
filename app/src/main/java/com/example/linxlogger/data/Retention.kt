package com.example.linxlogger.data

import com.example.linxlogger.ble.SensorStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Retention rules (pure, unit-tested; M9):
 *  - raw readings (1/min) are kept for [RAW_KEEP_MS] (14 days),
 *  - then rolled into **hourly** aggregates (UTC epoch hours — DST-proof), kept for [HOURLY_KEEP_MS] (60 days),
 *  - then rolled into **daily** aggregates per **local calendar day** (23/25 h on DST days), kept forever.
 *  - Upload guard (M10b): an hour with readings not yet uploaded stays raw until they are uploaded,
 *    at most [UNUPLOADED_KEEP_MS] (60 days) — the server then still gets every reading.
 * Only complete buckets entirely older than the boundary are processed, so re-running is a no-op.
 * Readings flagged severe (sensor fault) are left out of averages; CRC failures are never stored.
 */
object Retention {
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS
    const val RAW_KEEP_MS = 14 * DAY_MS
    const val HOURLY_KEEP_MS = 60 * DAY_MS
    const val UNUPLOADED_KEEP_MS = 60 * DAY_MS

    /** Start of the UTC epoch hour containing [epochMillis]. */
    fun hourStart(epochMillis: Long): Long = epochMillis - Math.floorMod(epochMillis, HOUR_MS)

    /** Raw readings before this instant (a whole hour, ≥ 14 days ago) are rolled into hourly rows. */
    fun rawBoundary(nowMillis: Long): Long = hourStart(nowMillis - RAW_KEEP_MS)

    /**
     * May this (complete, > 14 days old) hour be rolled up? Not while it holds readings that
     * are waiting for upload — unless the hour is older than the 60-day hard cap.
     */
    fun canRollUpHour(bucketStart: Long, hasWaitingUploads: Boolean, nowMillis: Long): Boolean =
        !hasWaitingUploads || bucketStart < hourStart(nowMillis - UNUPLOADED_KEEP_MS)

    /** Hourly rows starting before this instant (a local midnight, ≥ 60 days ago) are rolled into daily rows. */
    fun hourlyBoundary(nowMillis: Long, zone: ZoneId): Long =
        dayStart(localDate(nowMillis - HOURLY_KEEP_MS, zone), zone)

    /** Local calendar day an instant (or an hour bucket, by its start) belongs to. */
    fun localDate(epochMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    /** Local midnight of [date] (DST-safe: the day may be 23 or 25 h long). */
    fun dayStart(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Hourly aggregate of raw readings; null if none is usable (all severe or empty). */
    fun aggregate(points: List<RawPoint>): Aggregate? {
        val usable = points.filterNot { it.isSevere }
        if (usable.isEmpty()) return null
        return Aggregate(
            avgMgdl = usable.sumOf { it.mgdl } / usable.size,
            minMgdl = usable.minOf { it.mgdl },
            maxMgdl = usable.maxOf { it.mgdl },
            count = usable.size,
            sumSqMgdl = usable.sumOf { it.mgdl * it.mgdl },
            sensorMac = usable.groupingBy { it.sensorMac }.eachCount().maxBy { it.value }.key,
        )
    }

    /** Combine aggregates (e.g. the hours of one day), weighted by their reading counts. */
    fun combine(parts: List<Aggregate>): Aggregate? = parts.reduceOrNull { a, b -> a.merge(b) }
}

/** The fields retention needs from one raw reading. */
data class RawPoint(val epochMillis: Long, val mgdl: Double, val status: Int, val sensorMac: String) {
    val isSevere: Boolean get() = SensorStatus(status, 0, 0).isSevere
}

/**
 * Average/min/max over [count] readings (coverage: 60 = a full hour, 1440 = a full day).
 * [sumSqMgdl] = Σ mg/dL² (for the standard deviation / CV over any period, DB v4); null for
 * aggregates written before v4 = unknown.
 */
data class Aggregate(
    val avgMgdl: Double,
    val minMgdl: Double,
    val maxMgdl: Double,
    val count: Int,
    val sensorMac: String,
    val sumSqMgdl: Double? = null,
) {
    /** Weighted merge; the sensor with more readings wins the label. */
    fun merge(other: Aggregate): Aggregate {
        val n = count + other.count
        return Aggregate(
            avgMgdl = (avgMgdl * count + other.avgMgdl * other.count) / n,
            minMgdl = minOf(minMgdl, other.minMgdl),
            maxMgdl = maxOf(maxMgdl, other.maxMgdl),
            count = n,
            sensorMac = if (other.count > count) other.sensorMac else sensorMac,
            sumSqMgdl = if (sumSqMgdl != null && other.sumSqMgdl != null) sumSqMgdl + other.sumSqMgdl else null,
        )
    }
}
