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

    /** Connected to a session that started recently and has no stored reading yet. */
    fun isWarmingUp(state: BleState, session: SessionInfo?, lastReadingMillis: Long?, nowMillis: Long): Boolean {
        if (state !is BleState.Ready || session == null) return false
        val start = session.start.epochMillis
        if (nowMillis - start > WARM_UP_MAX_MS) return false
        return lastReadingMillis == null || lastReadingMillis < start
    }

    /** "Sensor warming up — started 19:16 (12 min ago)" */
    fun warmUpText(startMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val at = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(startMillis).atZone(zone))
        val min = ((nowMillis - startMillis) / 60_000L).coerceAtLeast(0)
        val ago = if (min < 60) "$min min ago" else "${min / 60} h ${min % 60} min ago"
        return "Sensor warming up — started $at ($ago)"
    }

    const val NOT_STARTED_TEXT = "New sensor not started yet — start it in the Linx app"
}
