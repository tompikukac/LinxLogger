package com.example.linxlogger.data

import java.time.ZoneId

/** Result of one retention run (for the log and tests). */
data class RetentionResult(val hoursRolledUp: Int, val rawDeleted: Int, val daysRolledUp: Int, val hourlyDeleted: Int)

/**
 * Applies [Retention] to the database. Idempotent; each bucket is its own transaction,
 * so an interrupted run loses nothing and the next run continues where it stopped.
 */
class RetentionJob(
    private val dao: RetentionDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Upload configured (M10b): keep not-yet-uploaded readings raw, up to 60 days. */
    private val keepUnuploaded: Boolean = false,
) {

    suspend fun run(nowMillis: Long = System.currentTimeMillis()): RetentionResult {
        var hours = 0; var rawDeleted = 0; var days = 0; var hourlyDeleted = 0

        // Raw → hourly: walk the existing data hour by hour (gaps are skipped, not iterated).
        val rawBoundary = Retention.rawBoundary(nowMillis)
        var from = Long.MIN_VALUE
        while (true) {
            val hour = Retention.hourStart(dao.oldestRawBetween(from, rawBoundary) ?: break)
            from = hour + Retention.HOUR_MS
            val waiting = keepUnuploaded && dao.pendingUploadCount(hour, from) > 0
            if (!Retention.canRollUpHour(hour, waiting, nowMillis)) continue  // kept raw until uploaded
            rawDeleted += dao.rollUpHour(hour)
            hours++
        }

        // Hourly → daily: by local calendar day.
        val hourlyBoundary = Retention.hourlyBoundary(nowMillis, zone)
        while (true) {
            val oldest = dao.oldestHourlyBefore(hourlyBoundary) ?: break
            val date = Retention.localDate(oldest, zone)
            val start = Retention.dayStart(date, zone)
            val end = Retention.dayStart(date.plusDays(1), zone)
            // Hours are assigned by their start; in half-hour zones the first hour of the
            // day can start before local midnight — include it so the loop always progresses.
            hourlyDeleted += dao.rollUpDay(date.toString(), minOf(start, oldest), end)
            days++
        }
        return RetentionResult(hours, rawDeleted, days, hourlyDeleted)
    }
}
