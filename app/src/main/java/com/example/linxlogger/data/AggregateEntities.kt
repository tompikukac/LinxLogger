package com.example.linxlogger.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** One UTC epoch hour of readings (older than 90 days), kept forever, see [Retention]. */
@Entity(tableName = "readings_hourly")
data class HourlyEntity(
    @PrimaryKey val hourStartMillis: Long,
    val avgMgdl: Double,
    val minMgdl: Double,
    val maxMgdl: Double,
    /** Readings averaged (60 = full hour). */
    val count: Int,
    val sensorMac: String,
    /** Σ mg/dL² (DB v4); null for rows written before = unknown. */
    val sumSqMgdl: Double? = null,
    /** Readings per time-in-range band (DB v5); null for rows written before = unknown. */
    val veryLowCount: Int? = null,
    val lowCount: Int? = null,
    val inRangeCount: Int? = null,
    val highCount: Int? = null,
    val veryHighCount: Int? = null,
) {
    val tir: TirCounts?
        get() = if (veryLowCount == null || lowCount == null || inRangeCount == null || highCount == null || veryHighCount == null) null
        else TirCounts(veryLowCount, lowCount, inRangeCount, highCount, veryHighCount)

    fun toAggregate() = Aggregate(avgMgdl, minMgdl, maxMgdl, count, sensorMac, sumSqMgdl, tir)

    companion object {
        fun from(hourStartMillis: Long, a: Aggregate) = HourlyEntity(
            hourStartMillis, a.avgMgdl, a.minMgdl, a.maxMgdl, a.count, a.sensorMac, a.sumSqMgdl,
            a.tir?.veryLow, a.tir?.low, a.tir?.inRange, a.tir?.high, a.tir?.veryHigh,
        )
    }
}
