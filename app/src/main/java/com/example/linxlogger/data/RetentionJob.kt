package com.example.linxlogger.data

/** Result of one retention run (for the log and tests). */
data class RetentionResult(val hoursRolledUp: Int, val rawDeleted: Int)

/**
 * Applies [Retention] to the database: raw readings older than 90 days → hourly rows.
 * Idempotent; each hour is its own transaction, so an interrupted run loses nothing and the
 * next run continues where it stopped.
 */
class RetentionJob(
    private val dao: RetentionDao,
    /** Upload configured (M10b): keep not-yet-uploaded readings raw, up to 180 days. */
    private val keepUnuploaded: Boolean = false,
) {

    suspend fun run(nowMillis: Long = System.currentTimeMillis()): RetentionResult {
        var hours = 0; var rawDeleted = 0
        // Walk the existing data hour by hour (gaps are skipped, not iterated).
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
        return RetentionResult(hours, rawDeleted)
    }
}
