package com.example.linxlogger.alarm

/** M20b-1: one alarm as the watch shows it (sent by the phone, posted as a notification by the watch app). */
data class WatchAlert(
    /** [AlarmType] name, or [TEST]. */
    val type: String,
    val title: String,
    val text: String,
    /** Urgent low: the watch's strong vibration pattern. */
    val urgent: Boolean,
    /** When the alarm went off (shown on the watch). */
    val timeMillis: Long,
    /** For the watch's "Snooze N min" button; 0 = no snooze button (test). */
    val snoozeMin: Int,
) {
    companion object {
        const val TEST = "TEST"
    }
}

/** Where alarms go to the watch (WatchSync); an interface so [GlucoseAlarms] stays free of the Wearable API. */
interface WatchAlertOut {
    /** Returns false if no watch is reachable (the alert is dropped, never sent late). */
    fun sendAlert(alert: WatchAlert): Boolean
    fun clearAlert(type: String)
}
