package com.example.linxlogger.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One UTC epoch hour of readings (14–60 days old), see [Retention]. */
@Entity(tableName = "readings_hourly")
data class HourlyEntity(
    @PrimaryKey val hourStartMillis: Long,
    val avgMgdl: Double,
    val minMgdl: Double,
    val maxMgdl: Double,
    /** Readings averaged (60 = full hour). */
    val count: Int,
    val sensorMac: String,
) {
    fun toAggregate() = Aggregate(avgMgdl, minMgdl, maxMgdl, count, sensorMac)

    companion object {
        fun from(hourStartMillis: Long, a: Aggregate) =
            HourlyEntity(hourStartMillis, a.avgMgdl, a.minMgdl, a.maxMgdl, a.count, a.sensorMac)
    }
}

/** One local calendar day of readings (> 60 days old), kept forever, see [Retention]. */
@Entity(tableName = "readings_daily", indices = [Index("dayStartMillis")])
data class DailyEntity(
    /** Local date, ISO "2026-12-04". */
    @PrimaryKey val localDate: String,
    /** Local midnight of that day (the day may be 23/25 h long). */
    val dayStartMillis: Long,
    val avgMgdl: Double,
    val minMgdl: Double,
    val maxMgdl: Double,
    /** Readings averaged (1440 = full day). */
    val count: Int,
    val sensorMac: String,
) {
    fun toAggregate() = Aggregate(avgMgdl, minMgdl, maxMgdl, count, sensorMac)

    companion object {
        fun from(localDate: String, dayStartMillis: Long, a: Aggregate) =
            DailyEntity(localDate, dayStartMillis, a.avgMgdl, a.minMgdl, a.maxMgdl, a.count, a.sensorMac)
    }
}
