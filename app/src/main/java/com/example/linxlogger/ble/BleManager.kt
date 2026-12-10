package com.example.linxlogger.ble

import android.content.Context
import com.example.linxlogger.ble.android.AndroidScheduler
import com.example.linxlogger.ble.android.AndroidWakeLock
import com.example.linxlogger.flavor.Flavor
import kotlinx.coroutines.flow.StateFlow

/**
 * Android entry point to the sensor connection: wires the Android implementations into
 * [CgmConnection] (joining, setup, reconnects, session end) and [CgmPoller] (RACP polling).
 * The logic itself is plain Kotlin and unit-tested with fakes. Main thread only.
 *
 * The CGM does NOT push live data on 0x2AA7 (the Linx app uses proprietary, encrypted F002/F003);
 * we poll the standard Record Access Control Point instead. Read-only.
 */
class BleManager(context: Context) {

    private val scheduler = AndroidScheduler()
    private val pollWakeLock = AndroidWakeLock(context, "LinxLogger:poll")
    // The phone's Bluetooth (real build) or the simulated sensor (mock build, M19).
    private val env = Flavor.bluetooth(context, scheduler, onNotificationBinder = { uuid ->
        // Grab the lock on the binder thread, before the hop to main, so the CPU can't go
        // back to sleep in between (the F003 tick is what wakes us with the screen off).
        if (uuid == BleConstants.LINX_TICK) pollWakeLock.acquire(CgmPoller.WAKE_LOCK_MAX_MS)
    })
    private val connection = CgmConnection(
        env, scheduler,
        connectWakeLock = AndroidWakeLock(context, "LinxLogger:connect"),
        pollWakeLock = pollWakeLock,
        log = EventLog(),
    )

    val state: StateFlow<BleState> = connection.state
    val log: StateFlow<List<String>> = connection.log.lines
    val session: StateFlow<SessionInfo?> = connection.session.info

    /** Receives every new CRC-valid record (main thread); the owner persists them (Room). */
    var recordSink: ((session: SessionStart, sensorMac: String, records: List<CgmRecord>) -> Unit)?
        get() = connection.poller.recordSink
        set(value) { connection.poller.recordSink = value }

    /** Newest stored offset of a session (database), so polling resumes instead of re-downloading. */
    var storedOffsetLookup: ((sessionStartMillis: Long, done: (Int?) -> Unit) -> Unit)?
        get() = connection.poller.storedOffsetLookup
        set(value) { connection.poller.storedOffsetLookup = value }

    fun connect(macAddress: String) = connection.connect(macAddress)
    fun showSessionEnded(macAddress: String, endedAtMillis: Long?) = connection.showSessionEnded(macAddress, endedAtMillis)
    fun disconnect() = connection.disconnect()
    fun release() = connection.release()
    fun reportError(message: String) = connection.reportError(message)
    /** Add a line to the event log from outside the BLE layer. */
    fun note(message: String) = connection.log.add(message)
    /** Fetch new records right now instead of waiting for the next poll. */
    fun refreshNow() = connection.poller.pollNow()
    fun diagnose(from: Int? = null) = if (from == null) connection.poller.diagnose() else connection.poller.diagnoseFrom(from)
    /** Called by the Doze-safe watchdog alarm (~every 5 min). */
    fun onWatchdog() = connection.onWatchdog()
}
