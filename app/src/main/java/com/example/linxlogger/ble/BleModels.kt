package com.example.linxlogger.ble

/** Connection state of the sensor, shown in the UI and the notification. */
sealed class BleState {
    data object Disconnected : BleState()
    data object Connecting : BleState()
    data object Connected : BleState()
    data object DiscoveringServices : BleState()
    data object Ready : BleState()
    /**
     * Joined, but the sensor's session hasn't been started yet (new sensor, 0x2AAA has no date)
     * — the Linx app starts it. We stay connected and re-read the session start every 30 s.
     */
    data object SensorNotStarted : BleState()
    /**
     * Link lost (not by the user), or no link yet. We never make the link ourselves:
     * we wait for the Linx app to reconnect and then join its link (ACL broadcast).
     * [attempt]/[nextRetryAtMillis] describe the fallback "is the link up?" checks.
     */
    data class WaitingForSensor(val attempt: Int = 0, val nextRetryAtMillis: Long? = null) : BleState()
    /** Phone Bluetooth is off; we reconnect automatically when it's turned back on. */
    data object BluetoothOff : BleState()
    /** The sensor's session is over (expired or stopped) — no point reconnecting. Waiting for a new sensor. */
    data class SessionEnded(val stoppedEarly: Boolean, val endedAtMillis: Long?) : BleState()
    data class Error(val message: String) : BleState()
}

/** A decoded record with its absolute time resolved. */
data class GlucoseReading(val record: CgmRecord, val epochMillis: Long) {
    val mmol: Double get() = record.mmol
}

/** What we know about the current sensor session. */
data class SessionInfo(
    val start: SessionStart,
    /** Expected session length (0x2AAB), null if not read. */
    val runTimeHours: Int? = null,
    /** Latest CGM Status (0x2AA9) annunciation. */
    val status: SensorStatus = SensorStatus.NONE,
) {
    val endsAtMillis: Long? get() = runTimeHours?.let { start.epochMillis + it * 3_600_000L }
}
