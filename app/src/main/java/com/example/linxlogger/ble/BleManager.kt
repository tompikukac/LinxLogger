package com.example.linxlogger.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

sealed class BleState {
    object Disconnected : BleState()
    object Connecting : BleState()
    object Connected : BleState()
    object DiscoveringServices : BleState()
    object Ready : BleState()
    /**
     * Link lost (not by the user), or no link yet. We never make the link ourselves:
     * we wait for the Linx app to reconnect and then join its link (ACL broadcast).
     * [attempt]/[nextRetryAtMillis] describe the fallback "is the link up?" checks.
     */
    data class WaitingForSensor(val attempt: Int = 0, val nextRetryAtMillis: Long? = null) : BleState()
    /** Phone Bluetooth is off; we reconnect automatically when it's turned back on. */
    object BluetoothOff : BleState()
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

private fun ByteArray.toHex() = joinToString(" ") { "%02X".format(it) }

/** Short name like "2AA7" for SIG-base UUIDs, full UUID otherwise. */
private fun UUID.short(): String {
    val s = toString()
    return if (s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).uppercase() else s
}

/**
 * Reads glucose from the Linx CGM without disturbing the official app.
 *
 * The CGM does NOT push live data on 0x2AA7 (the Linx app uses proprietary,
 * encrypted characteristics F002/F003). Instead we poll the standard Record
 * Access Control Point once a minute for records newer than the last one we
 * have; those records then arrive as 0x2AA7 notifications. This is read-only:
 * we never write to the CGM Specific Ops Control Point (session start/stop).
 */
@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    private val tag = "BleManager"

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter = bluetoothManager.adapter

    /** All data-state mutation happens on this (main) thread. */
    private val handler = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private var currentMac: String? = null
    /** True after the user pressed Disconnect — suppresses auto-reconnect. */
    private var userDisconnected = false

    /**
     * **Join only, never lead.** The sensor stops advertising once any phone client is
     * connected, and the Linx app finds it by scanning. If we made the link ourselves
     * (e.g. a pending autoConnect after a signal drop), the Linx app would never see the
     * sensor again and show "signal lost" while we keep reading (seen 2026-12-04, 16 min).
     * So we only connect (direct, autoConnect=false) while the link is already up, i.e.
     * the Linx app holds it; [aclReceiver] tells us when it comes up. Every [joinOrWait]
     * arms [reconnectAttempt] as a fallback check, with exponential backoff.
     */
    private val backoff = ReconnectBackoff()
    private val reconnectAttempt = Runnable { attemptReconnect() }

    /** When the link went down (for the "back after N min" log); null while online. */
    private var offlineSince: Long? = null

    /** Fires shortly after the session's scheduled end to stop polling a finished sensor. */
    private val sessionEndCheck = Runnable {
        if (sessionOver()) endSession(LinkDiagnosis.classify(System.currentTimeMillis(), sessionEndMillis(), cgmStatus))
    }

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> onBluetoothOff()
                BluetoothAdapter.STATE_ON -> onBluetoothOn()
            }
        }
    }

    /** The phone's link to our sensor came up (made by the Linx app) — join it. */
    private val aclReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val mac = currentMac ?: return
            if (!device?.address.equals(mac, ignoreCase = true)) return
            // Keep the CPU awake until we've joined; let the Linx app finish its own setup first.
            connectWakeLock.acquire(CONNECT_WAKE_LOCK_MAX_MS)
            handler.postDelayed({
                val st = _state.value
                if (!userDisconnected && gatt == null && (st is BleState.WaitingForSensor || st is BleState.Connecting)) {
                    addLog("Linx app reconnected to the sensor — joining")
                    joinOrWait(mac)
                } else if (gatt == null) releaseConnectWakeLock()
            }, JOIN_DELAY_MS)
        }
    }

    init {
        ContextCompat.registerReceiver(
            context, bluetoothStateReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            context, aclReceiver,
            IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private val _state = MutableStateFlow<BleState>(BleState.Disconnected)
    val state: StateFlow<BleState> = _state

    /**
     * Receives every new CRC-valid record (main thread) together with its session and
     * sensor. The owner persists them (M8: Room); the UI reads them back from there.
     */
    var recordSink: ((session: SessionStart, sensorMac: String, records: List<CgmRecord>) -> Unit)? = null

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    private val _session = MutableStateFlow<SessionInfo?>(null)
    val session: StateFlow<SessionInfo?> = _session

    // ── Session / polling state (main thread only) ───────────────────────
    private var sessionStart: SessionStart? = null
    private var currentOffset: Int? = null          // from CGM Status
    private var runTimeHours: Int? = null
    private var cgmStatus: SensorStatus = SensorStatus.NONE
    /** Newest time offset we have for the current session (memory or database). */
    private var lastKnownOffset: Int? = null

    /**
     * Looks up the newest stored offset of a session (database) and calls back with it
     * (any thread). Polling waits for the answer — otherwise the first poll could fetch
     * only the last 3 h and leave an older gap unfilled for good.
     */
    var storedOffsetLookup: ((sessionStartMillis: Long, done: (Int?) -> Unit) -> Unit)? = null

    /** When the stored-offset lookup started (0 = none pending). */
    private var lookupStartedAt = 0L
    private var pollDeferred = false
    private var racpBusy = false
    private var racpRequestedFrom = 0
    private var racpReceived = 0

    private val pollRunnable = Runnable { poll() }
    private var lastPollStartedAt = 0L

    /**
     * Held only while a poll round is in flight (≤ [WAKE_LOCK_MAX_MS]). With the screen
     * off the CPU may sleep between a GATT write and its response; Handler timers
     * don't advance in deep sleep either, so incoming BLE traffic (the F003 tick,
     * RACP indications) is what wakes us — and this lock keeps us awake to finish.
     */
    private val pollWakeLock: PowerManager.WakeLock =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LinxLogger:poll")
            .apply { setReferenceCounted(false) }

    private fun releasePollWakeLock() {
        if (pollWakeLock.isHeld) pollWakeLock.release()
    }

    /** Held from link-up until Ready (≤ [CONNECT_WAKE_LOCK_MAX_MS]) so setup can't stall mid-way. */
    private val connectWakeLock: PowerManager.WakeLock =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LinxLogger:connect")
            .apply { setReferenceCounted(false) }

    private fun releaseConnectWakeLock() {
        if (connectWakeLock.isHeld) connectWakeLock.release()
    }

    /**
     * Called by the Doze-safe watchdog alarm (~every 5 min). Handler timers may be
     * frozen in deep sleep, so check whether polling/reconnecting has stalled and kick it.
     * Main thread.
     */
    fun onWatchdog() {
        pollWakeLock.acquire(WAKE_LOCK_MAX_MS)
        val now = System.currentTimeMillis()
        when (_state.value) {
            is BleState.Ready -> {
                if (racpBusy && now - lastPollStartedAt > RACP_TIMEOUT_MS) {
                    addLog("Watchdog: RACP round stuck — resetting")
                    handler.removeCallbacks(racpTimeout)
                    racpBusy = false
                }
                if (!racpBusy && now - lastPollStartedAt > WATCHDOG_STALE_MS) {
                    addLog("Watchdog: no poll for ${(now - lastPollStartedAt) / 60_000} min — polling")
                    return poll()  // poll owns the wake lock now
                }
            }
            is BleState.WaitingForSensor, is BleState.Connecting,
            is BleState.DiscoveringServices, is BleState.Connected -> attemptReconnect()
            else -> Unit
        }
        if (!racpBusy) releasePollWakeLock()
    }
    private val racpTimeout = Runnable {
        addLog("RACP: no response in ${RACP_TIMEOUT_MS / 1000}s, giving up on this round")
        racpBusy = false
        releasePollWakeLock()
        scheduleNextPoll(gotNew = false)
    }

    // ── GATT operation queue ─────────────────────────────────────────────
    // Android allows only one outstanding GATT operation per client, so every
    // read/write is queued and the next one starts when its callback fires.
    private val opQueue = ArrayDeque<Pair<String, (BluetoothGatt) -> Boolean>>()
    private var opInFlight = false

    private fun enqueue(name: String, op: (BluetoothGatt) -> Boolean) {
        synchronized(opQueue) { opQueue.addLast(name to op) }
        runNext()
    }

    private fun runNext() {
        val g = gatt ?: return
        val next = synchronized(opQueue) {
            if (opInFlight) return
            opQueue.removeFirstOrNull()?.also { opInFlight = true }
        } ?: return
        val (name, op) = next
        if (!op(g)) {
            addLog("✗ $name: could not start")
            opDone()
        }
    }

    private fun opDone() {
        synchronized(opQueue) { opInFlight = false }
        runNext()
    }

    private fun clearQueue() = synchronized(opQueue) {
        opQueue.clear()
        opInFlight = false
    }

    // ── Public API ───────────────────────────────────────────────────────

    /** Main thread only. */
    fun connect(macAddress: String) {
        if (currentMac != null && !currentMac.equals(macAddress, ignoreCase = true)) {
            addLog("Switching sensor → clearing history")
            resetSessionData()
        }
        userDisconnected = false
        currentMac = macAddress
        backoff.reset()
        offlineSince = null
        if (!bluetoothAdapter.isEnabled) {
            addLog("Bluetooth is off — will connect when it's turned on")
            updateState(BleState.BluetoothOff)
            return
        }
        addLog("Connecting to $macAddress …")
        updateState(BleState.Connecting)
        joinOrWait(macAddress)
    }

    /**
     * Show "session ended" for a sensor we know is finished (e.g. persisted end time
     * on app start) without connecting to it.
     */
    fun showSessionEnded(macAddress: String, endedAtMillis: Long?) {
        currentMac = macAddress
        userDisconnected = false
        addLog("Sensor session ended — waiting for a new sensor")
        updateState(BleState.SessionEnded(stoppedEarly = false, endedAtMillis = endedAtMillis))
    }

    /** True while the phone has a link to the sensor (normally held by the Linx app). */
    private fun sensorLinkUp(mac: String): Boolean =
        bluetoothManager.getConnectedDevices(BluetoothProfile.GATT).any { it.address.equals(mac, ignoreCase = true) }

    /**
     * Close any previous GATT client; then join the sensor link if it's up, otherwise
     * wait for the Linx app to make it (see [aclReceiver]). Main thread only.
     */
    private fun joinOrWait(mac: String) {
        stopPolling()
        clearQueue()
        gatt?.close()
        gatt = null
        if (sensorLinkUp(mac)) {
            if (_state.value is BleState.WaitingForSensor) updateState(BleState.Connecting)
            val device = bluetoothAdapter.getRemoteDevice(mac)
            // Direct connect onto the existing link — never a pending background connect.
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            releaseConnectWakeLock()
            if (_state.value !is BleState.WaitingForSensor) {
                addLog("Waiting for the Linx app to connect to the sensor…")
                updateState(BleState.WaitingForSensor(backoff.attempt))
            }
        }
        scheduleReconnect()
    }

    /** Arm the next fresh-connect attempt (cancelled when we reach Ready). */
    private fun scheduleReconnect() {
        val delay = backoff.nextDelayMs()
        handler.removeCallbacks(reconnectAttempt)
        handler.postDelayed(reconnectAttempt, delay)
        if (_state.value is BleState.WaitingForSensor) {
            updateState(BleState.WaitingForSensor(backoff.attempt, System.currentTimeMillis() + delay))
        }
        Log.d(tag, "Reconnect watchdog #${backoff.attempt} in ${delay / 1000}s")
    }

    private fun attemptReconnect() {
        val mac = currentMac ?: return
        val st = _state.value
        if (userDisconnected || st is BleState.Ready || st is BleState.SessionEnded ||
            st is BleState.BluetoothOff || st is BleState.Error
        ) return
        if (sessionOver()) return endSession(LinkDiagnosis.classify(System.currentTimeMillis(), sessionEndMillis(), cgmStatus))
        if (sensorLinkUp(mac)) addLog("Not connected — joining the sensor link (attempt #${backoff.attempt})")
        joinOrWait(mac)
    }

    private fun onReady() {
        releaseConnectWakeLock()
        handler.removeCallbacks(reconnectAttempt)
        backoff.reset()
        updateState(BleState.Ready)
        startPolling()
    }

    /** Main thread. Link dropped without the user asking. */
    private fun onLinkLost(status: Int) {
        releaseConnectWakeLock()
        stopPolling()
        clearQueue()
        if (userDisconnected) {
            addLog("Disconnected (status=$status)")
            updateState(BleState.Disconnected)
            return
        }
        if (offlineSince == null) offlineSince = System.currentTimeMillis()
        val kind = LinkDiagnosis.classify(System.currentTimeMillis(), sessionEndMillis(), cgmStatus)
        if (kind != LossKind.TEMPORARY) return endSession(kind)

        // Close our client so nothing of ours is pending: the Linx app must make the new
        // link (see [aclReceiver]). History is kept; the first poll after rejoining backfills.
        gatt?.close()
        gatt = null
        updateState(BleState.WaitingForSensor(backoff.attempt))
        if (status == GATT_ERROR_133) {
            addLog("Link lost (GATT error 133) — retrying shortly")
            handler.postDelayed({ currentMac?.let { if (_state.value is BleState.WaitingForSensor) joinOrWait(it) } }, 1_000)
        } else {
            addLog("Link lost (status=$status) — waiting for the Linx app to reconnect")
            scheduleReconnect()
        }
    }

    private fun sessionEndMillis(): Long? = sessionStart?.let { s ->
        runTimeHours?.let { s.epochMillis + it * 3_600_000L }
    }

    private fun sessionOver() =
        LinkDiagnosis.isSessionOver(System.currentTimeMillis(), sessionEndMillis(), cgmStatus)

    /** Main thread. Stop everything for a finished sensor and wait for a new one. */
    private fun endSession(kind: LossKind) {
        stopPolling()
        clearQueue()
        handler.removeCallbacks(reconnectAttempt)
        handler.removeCallbacks(sessionEndCheck)
        gatt?.close()
        gatt = null
        val stopped = kind == LossKind.SESSION_STOPPED
        addLog(if (stopped) "Sensor reported session stopped" else "Sensor session expired")
        updateState(BleState.SessionEnded(stoppedEarly = stopped, endedAtMillis = sessionEndMillis()))
    }

    private fun onBluetoothOff() {
        if (_state.value is BleState.BluetoothOff) return
        stopPolling()
        clearQueue()
        handler.removeCallbacks(reconnectAttempt)
        gatt?.close()   // the GATT client is useless once the adapter is off
        gatt = null
        if (userDisconnected || currentMac == null || _state.value is BleState.SessionEnded) return
        if (offlineSince == null) offlineSince = System.currentTimeMillis()
        addLog("Bluetooth turned off — will reconnect when it's back")
        updateState(BleState.BluetoothOff)
    }

    private fun onBluetoothOn() {
        val mac = currentMac ?: return
        if (_state.value !is BleState.BluetoothOff || userDisconnected) return
        addLog("Bluetooth back on — reconnecting")
        backoff.reset()
        updateState(BleState.Connecting)
        // Give the stack a moment to finish coming up.
        handler.postDelayed({ if (_state.value is BleState.Connecting && gatt == null) joinOrWait(mac) }, 1_500)
    }

    /** Call when the owner goes away (ViewModel.onCleared). */
    fun release() {
        disconnect()
        try {
            context.unregisterReceiver(bluetoothStateReceiver)
            context.unregisterReceiver(aclReceiver)
        } catch (_: IllegalArgumentException) { /* not registered */ }
    }

    fun disconnect() {
        addLog("Disconnecting…")
        releaseConnectWakeLock()
        userDisconnected = true
        handler.removeCallbacks(reconnectAttempt)
        handler.removeCallbacks(sessionEndCheck)
        stopPolling()
        clearQueue()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        updateState(BleState.Disconnected)
    }

    private fun resetSessionData() {
        lastKnownOffset = null
        lookupStartedAt = 0L
        pollDeferred = false
        sessionStart = null
        currentOffset = null
        runTimeHours = null
        cgmStatus = SensorStatus.NONE
        _session.value = null
    }

    /** Add a line to the event log from outside the BLE layer. */
    fun note(message: String) = addLog(message)

    /** Surface a problem that happened outside the BLE stack (e.g. permissions denied). */
    fun reportError(message: String) {
        addLog("✗ $message")
        updateState(BleState.Error(message))
    }

    /** Fetch new records right now instead of waiting for the next poll. */
    fun refreshNow() = handler.post { poll() }

    // ── Polling ──────────────────────────────────────────────────────────

    private fun startPolling() {
        handler.removeCallbacks(pollRunnable)
        handler.post(pollRunnable)
    }

    private fun stopPolling() {
        handler.removeCallbacks(pollRunnable)
        handler.removeCallbacks(racpTimeout)
        racpBusy = false
        releasePollWakeLock()
    }

    /**
     * The Linx app's F003 notification arrives every minute right after the sensor
     * stores a record. It wakes the CPU even with the screen off, so use it to poll
     * now instead of waiting for a Handler timer that may be frozen in deep sleep.
     */
    private fun onLinxTick() {
        val skip = _state.value !is BleState.Ready || racpBusy ||
            System.currentTimeMillis() - lastPollStartedAt < TICK_MIN_GAP_MS
        if (skip) {
            if (!racpBusy) releasePollWakeLock()  // a running poll owns the lock otherwise
            return
        }
        Log.d(tag, "F003 tick → poll")
        poll()
    }

    private fun poll() {
        // Watchdog: normally replaced by scheduleNextPoll() when the RACP round ends.
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)

        if (racpBusy) return addLog("RACP: previous request still running, skipping")
        if (lookupStartedAt != 0L) {
            if (System.currentTimeMillis() - lookupStartedAt < LOOKUP_TIMEOUT_MS) {
                Log.d(tag, "Poll deferred — waiting for stored history lookup")
                pollDeferred = true
                return
            }
            addLog("Stored history lookup timed out — polling without it")
            lookupStartedAt = 0L
        }
        val g = gatt ?: return
        val service = g.getService(UUID.fromString(BleConstants.CGM_SERVICE))
        val racp = service?.getCharacteristic(UUID.fromString(BleConstants.RECORD_ACCESS_CP))
            ?: return addLog("RACP (0x2A52) not found")

        // Refresh sensor status (battery low, malfunction, …) alongside the data.
        service.getCharacteristic(UUID.fromString(BleConstants.CGM_STATUS))?.let { readCharacteristic(it) }

        // Resume after the newest record we have (seeded from the database on connect);
        // with no history, backfill the last few hours. Capped at 24 h per request.
        val from = Backfill.from(lastKnownOffset, currentOffset)

        // Opcode 0x01 Report Stored Records, operator 0x03 ≥, filter 0x01 Time Offset, uint16 LE
        val cmd = byteArrayOf(0x01, 0x03, 0x01, (from and 0xFF).toByte(), (from shr 8).toByte())
        pollWakeLock.acquire(WAKE_LOCK_MAX_MS)
        lastPollStartedAt = System.currentTimeMillis()
        racpBusy = true
        racpRequestedFrom = from
        racpReceived = 0
        handler.postDelayed(racpTimeout, RACP_TIMEOUT_MS)
        writeCharacteristic(racp, cmd, "RACP: records ≥ $from")
    }

    /**
     * The newest offset already stored for [sessionStartMillis] (from the database).
     * Ignored if it belongs to a different session. Main thread.
     */
    fun seedLastOffset(sessionStartMillis: Long, offset: Int) {
        if (sessionStart?.epochMillis != sessionStartMillis) return
        val known = lastKnownOffset
        if (known == null || offset > known) {
            Log.d(tag, "Resuming after stored offset $offset")
            lastKnownOffset = offset
        }
    }

    private fun onRacpResponse(v: ByteArray) {
        addLog("RACP: ${describeRacp(v)}")
        if (v.size >= 4 && (v[0].toInt() and 0xFF) == 0x06) {
            handler.removeCallbacks(racpTimeout)
            racpBusy = false
            releasePollWakeLock()
            if ((v[3].toInt() and 0xFF) == 0x01) addLog("RACP: received $racpReceived new record(s)")
            offlineSince?.let { since ->
                val min = (System.currentTimeMillis() - since) / 60_000
                addLog("Back online after $min min — $racpReceived reading(s) backfilled")
                offlineSince = null
            }
            scheduleNextPoll(gotNew = racpReceived > 0)
        }
    }

    /**
     * The CGM stores one record per minute, stamped at session start + N minutes
     * (i.e. at a fixed second of each minute). Poll a few seconds after the next
     * record is due instead of on a blind 60 s timer — cuts latency from up to
     * ~60 s to ~[POLL_SLACK_MS]. If the record wasn't there yet, retry sooner.
     */
    private fun scheduleNextPoll(gotNew: Boolean) {
        val start = sessionStart
        val latest = lastKnownOffset
        val delay = if (!gotNew || start == null || latest == null) {
            POLL_RETRY_EMPTY_MS
        } else {
            val nextDue = start.epochMillis + (latest + 1) * 60_000L + POLL_SLACK_MS
            nextDue - System.currentTimeMillis()
        }.coerceIn(POLL_MIN_MS, POLL_INTERVAL_MS)
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, delay)
        Log.d(tag, "Next poll in ${delay / 1000}s")
    }

    private fun onStatus(st: CgmStatus) {
        currentOffset = st.timeOffsetMin
        if (st.annunciation != cgmStatus) {
            val text = st.annunciation.messages.ifEmpty { listOf("OK") }.joinToString(", ")
            addLog("Sensor status: $text")
        }
        cgmStatus = st.annunciation
        publishSession()
        if (_state.value is BleState.Ready && sessionOver()) {
            endSession(LinkDiagnosis.classify(System.currentTimeMillis(), sessionEndMillis(), cgmStatus))
        }
    }

    private fun publishSession() {
        val start = sessionStart ?: return
        val info = SessionInfo(start, runTimeHours, cgmStatus)
        _session.value = info
        // Re-check shortly after the scheduled end (one last poll has run by then).
        info.endsAtMillis?.let { end ->
            handler.removeCallbacks(sessionEndCheck)
            val delay = end - System.currentTimeMillis() + SESSION_END_GRACE_MS
            if (delay > 0) handler.postDelayed(sessionEndCheck, delay)
        }
    }

    private fun onMeasurement(value: ByteArray) {
        val parsed = CgmParser.parseMeasurements(value)
        if (parsed.isEmpty()) return addLog("⇐ 2AA7: unparsed ${value.toHex()}")
        val bad = parsed.count { !it.crcOk }
        if (bad > 0) addLog("✗ 2AA7: $bad record(s) failed CRC, dropped")
        val good = parsed.filter { it.crcOk }
        if (good.isEmpty()) return
        // Only advance the resume point past records we actually hand on for storage —
        // dropped ones must be requested again by the next poll.
        val session = sessionStart ?: return addLog("✗ 2AA7: records before session start is known, dropped (will re-request)")
        val mac = currentMac ?: return addLog("✗ 2AA7: records without a selected sensor, dropped (will re-request)")
        racpReceived += good.size
        lastKnownOffset = maxOf(lastKnownOffset ?: -1, good.maxOf { it.timeOffsetMin })
        recordSink?.invoke(session, mac, good)
    }

    private fun onSessionStart(s: SessionStart) {
        if (sessionStart != null && sessionStart != s) {
            addLog("New sensor session detected")
            lastKnownOffset = null
        }
        sessionStart = s
        addLog("Session start: ${java.util.Date(s.epochMillis)}")
        publishSession()
        if (lastKnownOffset == null) lookUpStoredOffset(s)
    }

    /** Ask the database where this session's history ends; polling waits for the answer. */
    private fun lookUpStoredOffset(s: SessionStart) {
        val lookup = storedOffsetLookup ?: return
        lookupStartedAt = System.currentTimeMillis()
        lookup(s.epochMillis) { offset ->
            handler.post {
                if (sessionStart != s || lookupStartedAt == 0L) return@post  // stale or timed out
                lookupStartedAt = 0L
                if (offset != null) seedLastOffset(s.epochMillis, offset)
                if (pollDeferred) {
                    pollDeferred = false
                    startPolling()
                }
            }
        }
    }

    // ── GATT callbacks (binder threads → hop to main for data state) ─────

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Ignore late callbacks from a client we already closed/replaced.
            if (gatt !== this@BleManager.gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectWakeLock.acquire(CONNECT_WAKE_LOCK_MAX_MS)
                    addLog("Connected — discovering services…")
                    updateState(BleState.DiscoveringServices)
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    clearQueue()
                    handler.post { onLinkLost(status) }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                // Usually transient — let the reconnect watchdog open a fresh connection.
                addLog("Service discovery failed (status=$status) — will retry")
                return
            }
            addLog("Services discovered")
            updateState(BleState.Connected)

            val service = gatt.getService(UUID.fromString(BleConstants.CGM_SERVICE))
            if (service == null) {
                updateState(BleState.Error("CGM service (0x181F) not found"))
                return
            }
            fun char(uuid: String) = service.getCharacteristic(UUID.fromString(uuid))

            // 1. Session start time (to turn time offsets into wall-clock times)
            //    and current status (to know where "now" is for the first backfill).
            char(BleConstants.CGM_SESSION_START)?.let { readCharacteristic(it) }
            char(BleConstants.CGM_SESSION_RUN_TIME)?.let { readCharacteristic(it) }
            char(BleConstants.CGM_STATUS)?.let { readCharacteristic(it) }

            // Local-only registration for the Linx app's F003 tick (its CCCD is already
            // enabled by the Linx app — we never write it).
            char(BleConstants.LINX_TICK)?.let { gatt.setCharacteristicNotification(it, true) }

            // 2. Subscribe to measurements and the RACP response channel.
            char(BleConstants.CGM_MEASUREMENT)?.let { enableCccd(it) }
                ?: return updateState(BleState.Error("CGM Measurement (0x2AA7) not found"))
            char(BleConstants.RECORD_ACCESS_CP)?.let { enableCccd(it) }
                ?: return updateState(BleState.Error("RACP (0x2A52) not found"))

            // 3. Ready → start polling.
            enqueue("ready") {
                addLog("Setup complete ✓")
                handler.post { onReady() }
                opDone()
                true
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            val v = value.copyOf()
            when (characteristic.uuid) {
                UUID.fromString(BleConstants.CGM_MEASUREMENT) -> handler.post { onMeasurement(v) }
                UUID.fromString(BleConstants.RECORD_ACCESS_CP) -> handler.post { onRacpResponse(v) }
                UUID.fromString(BleConstants.LINX_TICK) -> {
                    // Grab the lock on the binder thread, before the hop to main, so the
                    // CPU can't go back to sleep in between.
                    pollWakeLock.acquire(WAKE_LOCK_MAX_MS)
                    handler.post { onLinxTick() }
                }
                else -> Log.v(tag, "⇐ ${characteristic.uuid.short()}: ${v.toHex()}")
            }
        }

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            onCharacteristicChanged(gatt, characteristic, characteristic.value ?: return)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            val id = characteristic.uuid.short()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d(tag, "Read $id: ${value.toHex()}")
                val v = value.copyOf()
                when (characteristic.uuid) {
                    UUID.fromString(BleConstants.CGM_SESSION_START) ->
                        CgmParser.parseSessionStart(v)?.let { s -> handler.post { onSessionStart(s) } }
                    UUID.fromString(BleConstants.CGM_STATUS) ->
                        CgmParser.parseStatus(v)?.let { st -> handler.post { onStatus(st) } }
                    UUID.fromString(BleConstants.CGM_SESSION_RUN_TIME) ->
                        CgmParser.parseSessionRunTimeHours(v)?.let { h ->
                            handler.post { runTimeHours = h; publishSession() }
                        }
                }
            } else {
                addLog("✗ Read $id failed (status=$status)")
            }
            opDone()
        }

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            onCharacteristicRead(gatt, characteristic, characteristic.value ?: ByteArray(0), status)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            val id = characteristic.uuid.short()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("✗ Write $id failed (status=$status)")
                if (characteristic.uuid == UUID.fromString(BleConstants.RECORD_ACCESS_CP)) {
                    // Typically 0xFE "procedure already in progress" when the Linx app
                    // is using RACP at the same moment — retry shortly.
                    handler.post {
                        handler.removeCallbacks(racpTimeout)
                        racpBusy = false
                        releasePollWakeLock()
                        handler.removeCallbacks(pollRunnable)
                        handler.postDelayed(pollRunnable, RACP_RETRY_MS)
                    }
                }
            }
            opDone()
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            val id = descriptor.characteristic.uuid.short()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                addLog("CCCD $id enabled ✓")
            } else {
                addLog("✗ CCCD $id failed (status=$status)")
            }
            opDone()
        }
    }

    // ── Operations ───────────────────────────────────────────────────────

    private fun readCharacteristic(c: BluetoothGattCharacteristic) =
        enqueue("read ${c.uuid.short()}") { it.readCharacteristic(c) }

    private fun writeCharacteristic(c: BluetoothGattCharacteristic, value: ByteArray, label: String) =
        enqueue(label) { g ->
            addLog("⇒ $label: ${value.toHex()}")
            val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, value, type) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }

    /** Write the CCCD: indications if supported (RACP), otherwise notifications. */
    private fun enableCccd(c: BluetoothGattCharacteristic) {
        val descriptor = c.getDescriptor(UUID.fromString(BleConstants.CCCD_UUID))
            ?: return addLog("CCCD not found on ${c.uuid.short()}")
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        else
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        enqueue("CCCD ${c.uuid.short()}") { g ->
            g.setCharacteristicNotification(c, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(descriptor)
            }
        }
    }

    // ── Diagnostics ──────────────────────────────────────────────────────

    /** Decode RACP responses (Bluetooth SIG RACP spec). */
    private fun describeRacp(v: ByteArray): String {
        if (v.isEmpty()) return "empty"
        return when (v[0].toInt() and 0xFF) {
            0x05 -> if (v.size >= 4) {
                val count = (v[2].toInt() and 0xFF) or ((v[3].toInt() and 0xFF) shl 8)
                "$count stored records"
            } else "count response (short)"
            0x06 -> if (v.size >= 4) {
                val req = v[2].toInt() and 0xFF
                val code = v[3].toInt() and 0xFF
                val text = when (code) {
                    0x01 -> "success"
                    0x02 -> "op code not supported"
                    0x03 -> "invalid operator"
                    0x04 -> "operator not supported"
                    0x05 -> "invalid operand"
                    0x06 -> "no new records"
                    0x07 -> "abort unsuccessful"
                    0x08 -> "procedure not completed"
                    0x09 -> "operand not supported"
                    else -> "code 0x%02X".format(code)
                }
                "response to op 0x%02X → %s".format(req, text)
            } else "response (short)"
            else -> "op 0x%02X: %s".format(v[0].toInt() and 0xFF, v.toHex())
        }
    }

    private fun updateState(state: BleState) {
        Log.d(tag, "State → $state")
        _state.value = state
    }

    private fun addLog(message: String) {
        Log.d(tag, message)
        _log.value = (_log.value + message).takeLast(300)
    }

    private companion object {
        /** Upper bound between polls; also the watchdog if a round never completes. */
        const val POLL_INTERVAL_MS = 60_000L
        /** Poll this long after a record is due (CGM needs a moment to store it). */
        const val POLL_SLACK_MS = 5_000L
        /** Retry delay when a round brought nothing new. */
        const val POLL_RETRY_EMPTY_MS = 15_000L
        const val POLL_MIN_MS = 3_000L
        /** BluetoothGatt.GATT_ERROR — Android's catch-all; the pending connection is dead. */
        const val GATT_ERROR_133 = 133
        /** Wait after the Linx app's link comes up before we join it. */
        const val JOIN_DELAY_MS = 2_000L
        /** Safety cap on the per-poll wake lock. */
        const val WAKE_LOCK_MAX_MS = 15_000L
        /** Ignore an F003 tick if we polled less than this long ago. */
        const val TICK_MIN_GAP_MS = 20_000L
        const val CONNECT_WAKE_LOCK_MAX_MS = 20_000L
        /** Poll without the stored offset if the database hasn't answered by then. */
        const val LOOKUP_TIMEOUT_MS = 10_000L
        /** Watchdog polls if the last poll is older than this (normal cadence is 1/min). */
        const val WATCHDOG_STALE_MS = 150_000L
        /** Re-check for session end this long after the scheduled end. */
        const val SESSION_END_GRACE_MS = 90_000L
        const val RACP_RETRY_MS = 5_000L
        const val RACP_TIMEOUT_MS = 30_000L
    }
}
