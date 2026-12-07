package com.example.linxlogger.device

import com.example.linxlogger.ble.BleState

/**
 * M17 (2026-12-07): when to pause monitoring because no sensor has been seen for a long time, and
 * when to resume. Pure, unit-tested.
 *
 * Paused = no foreground service, no ongoing notification, no watchdog, no sensor checks. It
 * resumes when the user opens the app and the Linx app is connected to a usable sensor (user's
 * choice: no automatic wake-up from the background, no notification while paused).
 */
object IdlePolicy {
    const val DEFAULT_DAYS = 7
    const val MIN_DAYS = 1
    const val MAX_DAYS = 30
    private const val DAY_MS = 24 * 3_600_000L

    fun clampDays(days: Int) = days.coerceIn(MIN_DAYS, MAX_DAYS)

    /** When the sensor was last seen: the newest of the last stored reading and the session end. */
    fun lastSeen(lastReadingMillis: Long?, sessionEndMillis: Long?): Long? =
        listOfNotNull(lastReadingMillis, sessionEndMillis).maxOrNull()

    /**
     * Pause when the sensor is gone (session over, or the link has been lost) and was last seen
     * at least [days] ago. Never without a known last-seen time (nothing recorded yet), and never
     * while connected, connecting, Bluetooth off (the user's own switch) or after Disconnect.
     */
    fun shouldPause(state: BleState, lastSeenMillis: Long?, nowMillis: Long, days: Int): Boolean {
        if (state !is BleState.SessionEnded && state !is BleState.WaitingForSensor) return false
        if (lastSeenMillis == null) return false
        return nowMillis - lastSeenMillis >= clampDays(days) * DAY_MS
    }

    /**
     * While paused: the sensor to resume with, or null to stay paused. A LinX sensor the Linx app
     * is connected to and that differs from the saved one is a new sensor ⇒ resume with it. The
     * saved sensor itself only counts if the Linx app is connected to it and its session hasn't
     * ended (e.g. the pause came from a long lost link, not a finished sensor).
     */
    fun resumeWith(
        saved: CgmDevice?,
        candidates: List<DeviceCandidate>,
        savedSessionEndMillis: Long?,
        nowMillis: Long,
    ): CgmDevice? {
        val selection = DeviceSelection.choose(saved, candidates, fallbackMac = null) ?: return null
        return when (selection.reason) {
            SelectionReason.SENSOR_CHANGED, SelectionReason.ONLY_CONNECTED_CGM -> selection.device
            SelectionReason.SAVED -> {
                val connected = candidates.any {
                    it.bonded && it.connectedNow && it.device.mac.equals(selection.device.mac, ignoreCase = true)
                }
                val ended = savedSessionEndMillis != null && nowMillis >= savedSessionEndMillis
                selection.device.takeIf { connected && !ended }
            }
            else -> null
        }
    }
}
