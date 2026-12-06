package com.example.linxlogger.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What we know about the sensor session (start, run time, latest status, current offset),
 * published as [SessionInfo]. Arms a check shortly after the scheduled end. Scheduler thread.
 */
class SessionTracker(private val scheduler: Scheduler, private val onEndDue: () -> Unit) {
    var start: SessionStart? = null
        private set
    var runTimeHours: Int? = null
        private set
    var status: SensorStatus = SensorStatus.NONE
        private set
    /** Current time offset of the sensor (from CGM Status). */
    var currentOffset: Int? = null
        private set

    private val _info = MutableStateFlow<SessionInfo?>(null)
    val info: StateFlow<SessionInfo?> = _info

    private val endCheck = Runnable { onEndDue() }

    fun endMillis(): Long? = start?.let { s -> runTimeHours?.let { s.epochMillis + it * 3_600_000L } }
    fun isOver() = LinkDiagnosis.isSessionOver(scheduler.now(), endMillis(), status)
    fun classify() = LinkDiagnosis.classify(scheduler.now(), endMillis(), status)

    /** Returns true if this is a different session than the one we had. */
    fun setStart(s: SessionStart): Boolean {
        val changed = start != null && start != s
        start = s
        publish()
        return changed
    }

    fun setRunTime(hours: Int) {
        runTimeHours = hours
        publish()
    }

    /** Returns the previous status (for "status changed" logging). */
    fun setStatus(st: CgmStatus): SensorStatus {
        val old = status
        currentOffset = st.timeOffsetMin
        status = st.annunciation
        publish()
        return old
    }

    fun reset() {
        start = null
        currentOffset = null
        runTimeHours = null
        status = SensorStatus.NONE
        _info.value = null
    }

    fun cancelEndCheck() = scheduler.cancel(endCheck)

    private fun publish() {
        val s = start ?: return
        val info = SessionInfo(s, runTimeHours, status)
        _info.value = info
        // Re-check shortly after the scheduled end (one last poll has run by then).
        info.endsAtMillis?.let { end ->
            scheduler.cancel(endCheck)
            val delay = end - scheduler.now() + END_GRACE_MS
            if (delay > 0) scheduler.postDelayed(endCheck, delay)
        }
    }

    companion object {
        /** Re-check for session end this long after the scheduled end. */
        const val END_GRACE_MS = 90_000L
    }
}
