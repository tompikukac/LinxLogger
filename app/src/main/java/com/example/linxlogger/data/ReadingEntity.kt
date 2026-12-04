package com.example.linxlogger.data

import androidx.room.Entity
import androidx.room.Index
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionStart

/**
 * One stored CGM record. Natural key = (session start, time offset): a sensor
 * session numbers its records 0, 1, 2 … minutes, and records never change, so
 * re-inserting one (backfill overlap, retry) is a no-op.
 */
@Entity(
    tableName = "readings",
    primaryKeys = ["sessionStartMillis", "timeOffsetMin"],
    indices = [Index("epochMillis"), Index("uploadedAt")],
)
data class ReadingEntity(
    val sessionStartMillis: Long,
    val timeOffsetMin: Int,
    /** Wall-clock time of the reading = session start + offset. */
    val epochMillis: Long,
    /** Raw value as reported by the sensor (mg/dL). Display converts to mmol/L. */
    val mgdl: Double,
    val status: Int,
    val calTemp: Int,
    val warning: Int,
    val sensorMac: String,
    /** When we received it (diagnostics: backfill vs live). */
    val receivedAtMillis: Long,
    /**
     * M10b upload state: null = waiting for upload, [SKIPPED] = never uploaded (severe
     * sensor fault), otherwise when the server accepted it. Re-sync = set back to null.
     */
    val uploadedAt: Long? = null,
) {
    fun toReading() = GlucoseReading(
        CgmRecord(timeOffsetMin, mgdl, status, calTemp, warning, crcOk = true),
        epochMillis,
    )

    companion object {
        /** [uploadedAt] marker for readings that are deliberately not uploaded. */
        const val SKIPPED = 0L

        fun from(record: CgmRecord, session: SessionStart, sensorMac: String, receivedAtMillis: Long) =
            ReadingEntity(
                sessionStartMillis = session.epochMillis,
                timeOffsetMin = record.timeOffsetMin,
                epochMillis = record.epochMillis(session),
                mgdl = record.mgdl,
                status = record.status,
                calTemp = record.calTemp,
                warning = record.warning,
                sensorMac = sensorMac,
                receivedAtMillis = receivedAtMillis,
            )
    }
}
