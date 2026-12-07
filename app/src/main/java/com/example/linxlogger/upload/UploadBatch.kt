package com.example.linxlogger.upload

import com.example.linxlogger.ble.SensorStatus
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.data.ReadingEntity

/** One prepared batch: what to send, and which rows it covers. */
data class PreparedBatch(
    val items: List<UploadItem>,
    /** Rows sent (marked uploaded after a 2xx). */
    val sent: List<ReadingEntity>,
    /** Severe sensor-fault readings: never uploaded, marked skipped. */
    val skipped: List<ReadingEntity>,
)

/** Pure: pending rows + their trend context → upload items (unit-tested). */
object UploadBatch {

    /**
     * [pending] oldest first; [context] = rows of the same sessions covering the
     * [Trend.WINDOW_MIN] minutes before each pending row (may include the pending rows).
     * Each reading gets the trend of the 15 minutes up to it — also when backfilled.
     */
    fun prepare(pending: List<ReadingEntity>, context: List<ReadingEntity>): PreparedBatch {
        val (skipped, sent) = pending.partition { SensorStatus(it.status, it.calTemp, it.warning).isSevere }
        val bySession = (context + pending)
            .filterNot { SensorStatus(it.status, it.calTemp, it.warning).isSevere }
            .groupBy { it.sessionStartMillis }
            .mapValues { (_, rows) -> rows.distinctBy { it.timeOffsetMin }.sortedBy { it.timeOffsetMin } }
        val items = sent.map { row ->
            val window = bySession[row.sessionStartMillis].orEmpty().filter {
                it.timeOffsetMin in (row.timeOffsetMin - Trend.WINDOW_MIN + 1)..row.timeOffsetMin
            }
            UploadItem(
                row.epochMillis, row.mgdl, Trend.from(window.map { it.timeOffsetMin to it.toReading().mmol }),
                status = row.status, warning = row.warning,
            )
        }
        return PreparedBatch(items, sent, skipped)
    }
}
