package com.example.linxlogger.ble

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A new sensor's first phases (seen at the sensor change 2026-12-10): first the session isn't
 * started ([BleState.SensorNotStarted]), then it is started but stores no records for a while
 * (warm-up — RACP answers "no records", the time offset counts up from 0). Pure.
 */
object SensorPhase {
    /** Beyond this a started session without a reading is not called warm-up any more. */
    const val WARM_UP_MAX_MS = 6 * 3_600_000L
    /** Linx warm-up (the Linx app says 1 hour, 2026-12-10): first reading ≈ session start + 60 min. */
    const val WARM_UP_MS = 60 * 60_000L

    /** Connected to a session that started recently and has no stored reading yet. */
    fun isWarmingUp(state: BleState, session: SessionInfo?, lastReadingMillis: Long?, nowMillis: Long): Boolean {
        if (state !is BleState.Ready || session == null) return false
        val start = session.start.epochMillis
        if (nowMillis - start > WARM_UP_MAX_MS) return false
        return lastReadingMillis == null || lastReadingMillis < start
    }

    /**
     * "Sensor warming up — first reading around 20:16 (in 38 min)"; once the hour is over
     * "Warm-up finished at 20:16, waiting for the first reading" (normally only for a minute).
     */
    fun warmUpText(startMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val ready = startMillis + WARM_UP_MS
        val at = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ready).atZone(zone))
        if (nowMillis >= ready) return "Warm-up finished at $at, waiting for the first reading"
        val min = (ready - nowMillis + 59_999L) / 60_000L   // rounded up: never "in 0 min" too early
        return "Sensor warming up — first reading around $at (in $min min)"
    }

    const val NOT_STARTED_TEXT = "New sensor not started yet — start it in the Linx app"
}
