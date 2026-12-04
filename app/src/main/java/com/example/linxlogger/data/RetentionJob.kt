package com.example.linxlogger.data

import java.time.ZoneId

/** Result of one retention run (for the log and tests). */
data class RetentionResult(val hoursRolledUp: Int, val rawDeleted: Int, val daysRolledUp: Int, val hourlyDeleted: Int)

/**
 * Applies [Retention] to the database. Idempotent; each bucket is its own transaction,
 * so an interrupted run loses nothing and the next run continues where it stopped.
 */
class RetentionJob(private val dao: RetentionDao, private val zone: ZoneId = ZoneId.systemDefault()) {

    suspend fun run(nowMillis: Long = System.currentTimeMillis()): RetentionResult {
        var hours = 0; var rawDeleted = 0; var days = 0; var hourlyDeleted = 0

        // Raw → hourly: walk the existing data hour by hour (gaps are skipped, not iterated).
        val rawBoundary = Retention.rawBoundary(nowMillis)
        while (true) {
            val oldest = dao.oldestRawBefore(rawBoundary) ?: break
            rawDeleted += dao.rollUpHour(Retention.hourStart(oldest))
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
