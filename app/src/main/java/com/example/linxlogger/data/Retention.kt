package com.example.linxlogger.data

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.ble.SensorStatus
import com.example.linxlogger.stats.TirBand

/**
 * Retention rules (pure, unit-tested; M9, revised 2026-12-06 — M15 item 16):
 *  - raw readings (1/min) are kept for [RAW_KEEP_MS] (90 days — AGP and time in range need every
 *    reading, and 90 days is their longest period),
 *  - then rolled into **hourly** aggregates (UTC epoch hours — DST-proof) with the minutes per
 *    time-in-range band, kept forever (~0.9 MB per year). No daily level any more.
 *  - Upload guard (M10b): an hour with readings not yet uploaded stays raw until they are uploaded,
 *    at most [UNUPLOADED_KEEP_MS] (180 days) — the server then still gets every reading.
 * Only complete hours entirely older than the boundary are processed, so re-running is a no-op.
 * Readings flagged severe (sensor fault) are left out of aggregates; CRC failures are never stored.
 */
object Retention {
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS
    const val RAW_KEEP_DAYS = 90
    const val RAW_KEEP_MS = RAW_KEEP_DAYS * DAY_MS
    const val UNUPLOADED_KEEP_MS = 180 * DAY_MS

    /** Start of the UTC epoch hour containing [epochMillis]. */
    fun hourStart(epochMillis: Long): Long = epochMillis - Math.floorMod(epochMillis, HOUR_MS)

    /** Raw readings before this instant (a whole hour, ≥ 90 days ago) are rolled into hourly rows. */
    fun rawBoundary(nowMillis: Long): Long = hourStart(nowMillis - RAW_KEEP_MS)

    /**
     * May this (complete, > 90 days old) hour be rolled up? Not while it holds readings that
     * are waiting for upload — unless the hour is older than the 180-day hard cap.
     */
    fun canRollUpHour(bucketStart: Long, hasWaitingUploads: Boolean, nowMillis: Long): Boolean =
        !hasWaitingUploads || bucketStart < hourStart(nowMillis - UNUPLOADED_KEEP_MS)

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
            tir = TirCounts.of(usable.map { it.mgdl / MGDL_PER_MMOL }),
        )
    }
}

/** The fields retention needs from one raw reading. */
data class RawPoint(val epochMillis: Long, val mgdl: Double, val status: Int, val sensorMac: String) {
    val isSevere: Boolean get() = SensorStatus(status, 0, 0).isSevere
}

/**
 * Readings per time-in-range band (the five consensus bands of [TirBand], on the displayed value),
 * so time in range stays exact after averaging (DB v5).
 */
data class TirCounts(val veryLow: Int, val low: Int, val inRange: Int, val high: Int, val veryHigh: Int) {
    val total: Int get() = veryLow + low + inRange + high + veryHigh
    operator fun plus(o: TirCounts) =
        TirCounts(veryLow + o.veryLow, low + o.low, inRange + o.inRange, high + o.high, veryHigh + o.veryHigh)
    operator fun get(band: TirBand): Int = when (band) {
        TirBand.VERY_LOW -> veryLow
        TirBand.LOW -> low
        TirBand.IN_RANGE -> inRange
        TirBand.HIGH -> high
        TirBand.VERY_HIGH -> veryHigh
    }

    companion object {
        val ZERO = TirCounts(0, 0, 0, 0, 0)
        fun of(mmol: List<Double>): TirCounts {
            val c = mmol.groupingBy { TirBand.of(it) }.eachCount()
            return TirCounts(c[TirBand.VERY_LOW] ?: 0, c[TirBand.LOW] ?: 0, c[TirBand.IN_RANGE] ?: 0,
                c[TirBand.HIGH] ?: 0, c[TirBand.VERY_HIGH] ?: 0)
        }
    }
}

/**
 * Average/min/max over [count] readings (60 = a full hour). [sumSqMgdl] = Σ mg/dL² (for SD / CV,
 * DB v4) and [tir] = readings per band (DB v5); null for aggregates written before = unknown.
 */
data class Aggregate(
    val avgMgdl: Double,
    val minMgdl: Double,
    val maxMgdl: Double,
    val count: Int,
    val sensorMac: String,
    val sumSqMgdl: Double? = null,
    val tir: TirCounts? = null,
) {
    /** Weighted merge; the sensor with more readings wins the label. Unknown parts stay unknown. */
    fun merge(other: Aggregate): Aggregate {
        val n = count + other.count
        return Aggregate(
            avgMgdl = (avgMgdl * count + other.avgMgdl * other.count) / n,
            minMgdl = minOf(minMgdl, other.minMgdl),
            maxMgdl = maxOf(maxMgdl, other.maxMgdl),
            count = n,
            sensorMac = if (other.count > count) other.sensorMac else sensorMac,
            sumSqMgdl = if (sumSqMgdl != null && other.sumSqMgdl != null) sumSqMgdl + other.sumSqMgdl else null,
            tir = if (tir != null && other.tir != null) tir + other.tir else null,
        )
    }
}
