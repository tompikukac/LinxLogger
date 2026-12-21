package com.example.linxlogger.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Reads glucose from the Linx CGM without disturbing the official app — the connection side:
 * joining the link, setup, reconnecting, Bluetooth on/off, session end. Polling is [CgmPoller].
 *
 * **Join only, never lead.** The sensor stops advertising once any phone client is connected,
 * and the Linx app finds it by scanning. If we made the link ourselves (e.g. a pending
 * autoConnect after a signal drop), the Linx app would never see the sensor again and show
 * "signal lost" while we keep reading (seen 2026-12-04, 16 min). So we only connect (direct,
 * autoConnect=false) while the link is already up, i.e. the Linx app holds it; the link-up
 * event tells us when it comes up. Every [joinOrWait] arms a fallback check with exponential
 * backoff.
 *
 * **Step back to check the Linx app is still there** (incident 2026-12-21): the Linx app can close
 * its own client without the link dropping (seen 16:21, likely one of its restarts). Our client
 * then kept the link up alone, the sensor stayed silent, and the Linx app scanned in vain for 20+
 * min while we kept reading. Android shows no app whether another app is connected, and the F003
 * tick comes from the sensor itself (it kept coming with the Linx app force-stopped), so every
 * [PRESENCE_CHECK_MS] we close our client for [PRESENCE_WAIT_MS] ([checkLinxPresent]): if the
 * link is still up, the Linx app holds it ⇒ rejoin quietly (no state change shown, setup logged
 * to logcat only); if not, the link is free, the sensor advertises again, and we wait for the
 * Linx app to reconnect like after a link loss.
 *
 * Read-only: we never write to the CGM Specific Ops Control Point (session start/stop).
 * Pure Kotlin over [BluetoothEnvironment]/[Scheduler]; everything runs on the scheduler thread.
 */
class CgmConnection(
    private val env: BluetoothEnvironment,
    private val scheduler: Scheduler,
    private val connectWakeLock: WakeLock,
    pollWakeLock: WakeLock,
    val log: EventLog,
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
) : GattEvents, BluetoothEnvironment.Listener {

    /** The real state the logic runs on. */
    private val _state = MutableStateFlow<BleState>(BleState.Disconnected)
    /** What the UI sees: the same, minus the in-between states of a quiet rejoin. */
    private val _shown = MutableStateFlow<BleState>(BleState.Disconnected)
    val state: StateFlow<BleState> = _shown

    private var client: GattClient? = null
    private var currentMac: String? = null
    /** True after the user pressed Disconnect — suppresses auto-reconnect. */
    private var userDisconnected = false

    val session: SessionTracker = SessionTracker(scheduler) {
        if (session.isOver()) endSession(session.classify())
    }
    val poller = CgmPoller(
        scheduler, pollWakeLock, log, session,
        client = { client?.takeIf { _state.value is BleState.Ready } },
        isReady = { _state.value is BleState.Ready },
        sensorMac = { currentMac },
    )

    private val reconnectTask = Runnable { attemptReconnect() }

    /** When we last (re)joined or checked that the Linx app is on the link. */
    private var lastPresenceCheckAt = 0L
    /** Our client is closed for a presence check; [presenceResultTask] decides. */
    private var checkingPresence = false
    /** Rejoining after a presence check found the Linx app: show nothing, log to logcat only. */
    private var quietRejoin = false
    private val presenceResultTask = Runnable { afterPresenceCheck() }

    /** The last 0x2AAA read had no date: the sensor's session isn't started yet. */
    private var startUnset = false
    /** While [BleState.SensorNotStarted]: re-read the session start until the Linx app starts it. */
    private val startCheckTask = Runnable { checkSessionStarted() }

    init {
        env.setListener(this)
        // Our timed poll usually starts just before the F003 tick, so the tick finds a round
        // running — the end of a round is the reliable moment for the presence check.
        poller.onRoundDone = { if (presenceCheckDue()) checkLinxPresent() }
    }

    // ── Public API ───────────────────────────────────────────────────────

    fun connect(mac: String) {
        if (currentMac != null && !currentMac.equals(mac, ignoreCase = true)) {
            log.add("Switching sensor → forgetting the old session")
            startUnset = false
            poller.reset()
            session.reset()
        }
        userDisconnected = false
        currentMac = mac
        backoff.reset()
        poller.offlineSince = null
        if (!env.isEnabled) {
            log.add("Bluetooth is off — will connect when it's turned on")
            updateState(BleState.BluetoothOff)
            return
        }
        log.add("Connecting to $mac …")
        updateState(BleState.Connecting)
        joinOrWait(mac)
    }

    /** Show "session ended" for a sensor we know is finished, without connecting. */
    fun showSessionEnded(mac: String, endedAtMillis: Long?) {
        currentMac = mac
        userDisconnected = false
        log.add("Sensor session ended — waiting for a new sensor")
        updateState(BleState.SessionEnded(stoppedEarly = false, endedAtMillis = endedAtMillis))
    }

    fun disconnect() {
        log.add("Disconnecting…")
        connectWakeLock.release()
        userDisconnected = true
        scheduler.cancel(reconnectTask)
        scheduler.cancel(presenceResultTask)
        checkingPresence = false
        session.cancelEndCheck()
        poller.stop()
        client?.disconnect()
        closeClient()
        updateState(BleState.Disconnected)
    }

    /** The owner goes away. */
    fun release() {
        disconnect()
        env.release()
    }

    /** Surface a problem that happened outside the BLE stack (e.g. permissions denied). */
    fun reportError(message: String) {
        log.add("✗ $message")
        updateState(BleState.Error(message))
    }

    /** Doze-safe watchdog (~every 5 min): kick stalled polling or reconnecting. */
    fun onWatchdog() {
        when (_state.value) {
            is BleState.Ready -> if (presenceCheckDue()) checkLinxPresent() else poller.onWatchdog()
            is BleState.SensorNotStarted -> checkSessionStarted()
            is BleState.WaitingForSensor, is BleState.Connecting,
            is BleState.DiscoveringServices, is BleState.Connected -> attemptReconnect()
            else -> Unit
        }
    }

    // ── Joining / reconnecting ───────────────────────────────────────────

    /** Close any previous client; join the sensor link if it's up, otherwise wait for it. */
    private fun joinOrWait(mac: String) {
        poller.stop()
        closeClient()
        if (env.isLinkUp(mac)) {
            if (_state.value is BleState.WaitingForSensor) updateState(BleState.Connecting)
            client = env.connect(mac, this)
        } else {
            connectWakeLock.release()
            if (_state.value !is BleState.WaitingForSensor) {
                log.add("Waiting for the Linx app to connect to the sensor…")
                updateState(BleState.WaitingForSensor(backoff.attempt))
            }
        }
        scheduleReconnect()
    }

    /** Arm the next fallback check (cancelled when we reach Ready). */
    private fun scheduleReconnect() {
        val delay = backoff.nextDelayMs()
        scheduler.cancel(reconnectTask)
        scheduler.postDelayed(reconnectTask, delay)
        if (_state.value is BleState.WaitingForSensor) {
            updateState(BleState.WaitingForSensor(backoff.attempt, scheduler.now() + delay))
        }
        log.debug("Reconnect watchdog #${backoff.attempt} in ${delay / 1000}s")
    }

    private fun attemptReconnect() {
        val mac = currentMac ?: return
        val st = _state.value
        if (userDisconnected || checkingPresence || st is BleState.Ready || st is BleState.SensorNotStarted ||
            st is BleState.SessionEnded || st is BleState.BluetoothOff || st is BleState.Error
        ) return
        if (session.isOver()) return endSession(session.classify())
        if (env.isLinkUp(mac)) log.add("Not connected — joining the sensor link (attempt #${backoff.attempt})")
        joinOrWait(mac)
    }

    private fun onReady() {
        connectWakeLock.release()
        scheduler.cancel(reconnectTask)
        scheduler.cancel(startCheckTask)
        backoff.reset()
        if (session.start == null && startUnset) {
            // A new sensor the Linx app hasn't started yet: no records exist and their times
            // couldn't be resolved anyway. Stay joined and wait for the session to start.
            log.add("Sensor session not started yet — waiting for the Linx app to start it")
            updateState(BleState.SensorNotStarted)
            scheduler.postDelayed(startCheckTask, START_CHECK_MS)
            return
        }
        updateState(BleState.Ready)
        quietRejoin = false
        lastPresenceCheckAt = scheduler.now()
        poller.start()
    }

    // ── Is the Linx app still on the link? (after an RACP round, on a tick or from the watchdog) ───────────────────────────────

    private fun presenceCheckDue() = _state.value is BleState.Ready && !checkingPresence &&
        !poller.isBusy && scheduler.now() - lastPresenceCheckAt >= PRESENCE_CHECK_MS

    /** Let go of the link for a moment: only another client (the Linx app) can keep it up. */
    private fun checkLinxPresent() {
        log.debug("Presence check: closing our client to see if the Linx app holds the link")
        connectWakeLock.acquire(CONNECT_WAKE_LOCK_MAX_MS)
        poller.stop()
        lastPresenceCheckAt = scheduler.now()
        checkingPresence = true
        quietRejoin = true
        closeClient()
        updateState(BleState.Connecting)          // hidden while quiet
        scheduler.postDelayed(presenceResultTask, PRESENCE_WAIT_MS)
    }

    private fun afterPresenceCheck() {
        checkingPresence = false
        val mac = currentMac ?: return
        if (userDisconnected || client != null || _state.value !is BleState.Connecting) return
        if (env.isLinkUp(mac)) {
            log.debug("Presence check: the Linx app is on the link — rejoining")
            joinOrWait(mac)
        } else {
            quietRejoin = false
            log.add("The Linx app was no longer on the sensor link — released it so the Linx app can reconnect")
            if (poller.offlineSince == null) poller.offlineSince = lastPresenceCheckAt
            connectWakeLock.release()
            updateState(BleState.WaitingForSensor(backoff.attempt))
            scheduleReconnect()
        }
    }

    /** Event-log line, or logcat only during a quiet rejoin (every 10 min — would flood the log). */
    private fun info(message: String) = if (quietRejoin) log.debug(message) else log.add(message)

    /** Re-read the session start (and run time / status, also unset before the start). */
    private fun checkSessionStarted() {
        scheduler.cancel(startCheckTask)
        val c = client ?: return
        if (_state.value !is BleState.SensorNotStarted) return
        c.read(BleConstants.CGM_SESSION_START)
        c.read(BleConstants.CGM_SESSION_RUN_TIME)
        c.read(BleConstants.CGM_STATUS)
        scheduler.postDelayed(startCheckTask, START_CHECK_MS)
    }

    /** Link dropped without the user asking. */
    private fun onLinkLost(status: Int) {
        connectWakeLock.release()
        poller.stop()
        if (userDisconnected) {
            log.add("Disconnected (status=$status)")
            updateState(BleState.Disconnected)
            return
        }
        if (poller.offlineSince == null) poller.offlineSince = scheduler.now()
        val kind = session.classify()
        if (kind != LossKind.TEMPORARY) return endSession(kind)

        // Close our client so nothing of ours is pending: the Linx app must make the new
        // link. History is kept; the first poll after rejoining backfills.
        closeClient()
        updateState(BleState.WaitingForSensor(backoff.attempt))
        if (status == GATT_ERROR_133) {
            log.add("Link lost (GATT error 133) — retrying shortly")
            scheduler.postDelayed({ currentMac?.let { if (_state.value is BleState.WaitingForSensor) joinOrWait(it) } }, RETRY_133_MS)
        } else {
            log.add("Link lost (status=$status) — waiting for the Linx app to reconnect")
            scheduleReconnect()
        }
    }

    /** Stop everything for a finished sensor and wait for a new one. */
    private fun endSession(kind: LossKind) {
        poller.stop()
        scheduler.cancel(reconnectTask)
        session.cancelEndCheck()
        closeClient()
        val stopped = kind == LossKind.SESSION_STOPPED
        log.add(if (stopped) "Sensor reported session stopped" else "Sensor session expired")
        updateState(BleState.SessionEnded(stoppedEarly = stopped, endedAtMillis = session.endMillis()))
    }

    private fun closeClient() {
        client?.close()
        client = null
    }

    // ── Bluetooth environment events ─────────────────────────────────────

    override fun onBluetoothOff() {
        if (_state.value is BleState.BluetoothOff) return
        poller.stop()
        scheduler.cancel(reconnectTask)
        closeClient()   // the client is useless once the adapter is off
        if (userDisconnected || currentMac == null || _state.value is BleState.SessionEnded) return
        if (poller.offlineSince == null) poller.offlineSince = scheduler.now()
        log.add("Bluetooth turned off — will reconnect when it's back")
        updateState(BleState.BluetoothOff)
    }

    override fun onBluetoothOn() {
        val mac = currentMac ?: return
        if (_state.value !is BleState.BluetoothOff || userDisconnected) return
        log.add("Bluetooth back on — reconnecting")
        backoff.reset()
        updateState(BleState.Connecting)
        // Give the stack a moment to finish coming up.
        scheduler.postDelayed({ if (_state.value is BleState.Connecting && client == null) joinOrWait(mac) }, BT_ON_DELAY_MS)
    }

    /** The link to our sensor came up (made by the Linx app) — join it. */
    override fun onLinkUp(mac: String) {
        log.debug("Link up: …${mac.takeLast(5)}")
        val ours = currentMac ?: return
        if (!mac.equals(ours, ignoreCase = true)) return
        // Keep the CPU awake until we've joined; let the Linx app finish its own setup first.
        connectWakeLock.acquire(CONNECT_WAKE_LOCK_MAX_MS)
        scheduler.postDelayed({
            val st = _state.value
            if (!userDisconnected && client == null && (st is BleState.WaitingForSensor || st is BleState.Connecting)) {
                log.add("Linx app reconnected to the sensor — joining")
                joinOrWait(ours)
            } else if (client == null) connectWakeLock.release()
        }, JOIN_DELAY_MS)
    }

    // ── GATT events (ignored from a client we already closed/replaced) ───

    override fun onConnected(client: GattClient) {
        if (client !== this.client) return
        connectWakeLock.acquire(CONNECT_WAKE_LOCK_MAX_MS)
        info("Connected — discovering services…")
        updateState(BleState.DiscoveringServices)
        client.discoverServices()
    }

    override fun onDisconnected(client: GattClient, status: Int) {
        if (client !== this.client) return
        onLinkLost(status)
    }

    override fun onServicesDiscovered(client: GattClient, success: Boolean, status: Int) {
        if (client !== this.client) return
        if (!success) {
            // Usually transient — let the reconnect watchdog open a fresh connection.
            log.add("Service discovery failed (status=$status) — will retry")
            return
        }
        info("Services discovered")
        updateState(BleState.Connected)
        if (!client.hasService()) return updateState(BleState.Error("CGM service (0x181F) not found"))

        // 1. Session start (time offsets → wall-clock), run time, current status.
        client.read(BleConstants.CGM_SESSION_START)
        client.read(BleConstants.CGM_SESSION_RUN_TIME)
        client.read(BleConstants.CGM_STATUS)

        // Local-only registration for the Linx app's F003 tick (its CCCD is already
        // enabled by the Linx app — we never write it).
        client.listenLocally(BleConstants.LINX_TICK)

        // 2. Subscribe to measurements and the RACP response channel.
        if (!client.hasCharacteristic(BleConstants.CGM_MEASUREMENT)) return updateState(BleState.Error("CGM Measurement (0x2AA7) not found"))
        client.enableNotifications(BleConstants.CGM_MEASUREMENT)
        if (!client.hasCharacteristic(BleConstants.RECORD_ACCESS_CP)) return updateState(BleState.Error("RACP (0x2A52) not found"))
        client.enableNotifications(BleConstants.RECORD_ACCESS_CP)

        // 3. Ready → start polling.
        client.afterPending {
            if (client !== this.client) return@afterPending
            info("Setup complete ✓")
            onReady()
        }
    }

    override fun onRead(client: GattClient, uuid: String, value: ByteArray?, status: Int) {
        if (client !== this.client) return
        if (value == null) return log.add("✗ Read ${shortUuid(uuid)} failed (status=$status)")
        log.debug("Read ${shortUuid(uuid)}: ${value.toHex()}")
        // Bytes from the sensor must never crash the app (a bad value would loop: crash →
        // restart → same read → crash).
        try {
            when (uuid) {
                BleConstants.CGM_SESSION_START -> {
                    val s = CgmParser.parseSessionStart(value)
                    if (s != null) onSessionStart(s)
                    else if (CgmParser.isSessionStartUnset(value)) {
                        if (!startUnset) log.add("Session start not set — the sensor hasn't been started yet")
                        startUnset = true
                    } else log.add("✗ Session start not understood: ${value.toHex()}")
                }
                BleConstants.CGM_STATUS -> CgmParser.parseStatus(value)?.let { onStatus(it) }
                // 0 h = not set (a sensor before its session start) — never "ended at the start".
                BleConstants.CGM_SESSION_RUN_TIME -> CgmParser.parseSessionRunTimeHours(value)?.takeIf { it > 0 }?.let { session.setRunTime(it) }
            }
        } catch (e: RuntimeException) {
            log.add("✗ Read ${shortUuid(uuid)} not understood (${e.javaClass.simpleName}): ${value.toHex()}")
        }
    }

    override fun onWrite(client: GattClient, uuid: String, success: Boolean, status: Int) {
        if (client !== this.client || success) return
        log.add("✗ Write ${shortUuid(uuid)} failed (status=$status)")
        if (uuid == BleConstants.RECORD_ACCESS_CP) poller.onRacpWriteFailed()
    }

    override fun onNotificationsEnabled(client: GattClient, uuid: String, success: Boolean, status: Int) {
        if (client !== this.client) return
        info(if (success) "CCCD ${shortUuid(uuid)} enabled ✓" else "✗ CCCD ${shortUuid(uuid)} failed (status=$status)")
    }

    override fun onChanged(client: GattClient, uuid: String, value: ByteArray) {
        if (client !== this.client) return
        try {
            when (uuid) {
                BleConstants.CGM_MEASUREMENT -> poller.onMeasurement(value)
                BleConstants.RECORD_ACCESS_CP -> poller.onRacpResponse(value)
                BleConstants.LINX_TICK -> if (presenceCheckDue()) checkLinxPresent() else poller.onTick()
                else -> log.debug("⇐ ${shortUuid(uuid)}: ${value.toHex()}")
            }
        } catch (e: RuntimeException) {
            log.add("✗ ${shortUuid(uuid)} not understood (${e.javaClass.simpleName}): ${value.toHex()}")
        }
    }

    override fun onCannotStart(client: GattClient, name: String) {
        if (client !== this.client) return
        log.add("✗ $name: could not start")
    }

    // ── Session data ─────────────────────────────────────────────────────

    private fun onSessionStart(s: SessionStart) {
        startUnset = false
        if (session.setStart(s)) {
            log.add("New sensor session detected")
            poller.onNewSession()
        }
        info("Session start: ${java.util.Date(s.epochMillis)}")
        poller.onSessionStart(s)
        if (_state.value is BleState.SensorNotStarted) {
            log.add("Sensor session started — warming up")
            onReady()
        }
    }

    private fun onStatus(st: CgmStatus) {
        val old = session.setStatus(st)
        if (st.annunciation != old) {
            val text = st.annunciation.messages.ifEmpty { listOf("OK") }.joinToString(", ")
            log.add("Sensor status: $text")
        }
        if (_state.value is BleState.Ready && session.isOver()) endSession(session.classify())
    }

    private fun updateState(state: BleState) {
        log.debug("State → $state")
        _state.value = state
        val inBetween = state is BleState.Connecting || state is BleState.DiscoveringServices || state is BleState.Connected
        if (quietRejoin && inBetween) return
        if (state !is BleState.Ready) quietRejoin = false
        _shown.value = state
    }

    private fun shortUuid(uuid: String) = java.util.UUID.fromString(uuid).short()

    companion object {
        /** BluetoothGatt.GATT_ERROR — Android's catch-all; the pending connection is dead. */
        const val GATT_ERROR_133 = 133
        const val RETRY_133_MS = 1_000L
        /** Wait after the Linx app's link comes up before we join it. */
        const val JOIN_DELAY_MS = 2_000L
        const val BT_ON_DELAY_MS = 1_500L
        const val CONNECT_WAKE_LOCK_MAX_MS = 20_000L
        /** Re-read the session start this often while the sensor isn't started. */
        const val START_CHECK_MS = 30_000L
        /** How often we step back to check the Linx app still holds the link (user, 2026-12-21). */
        const val PRESENCE_CHECK_MS = 10 * 60_000L
        /** How long our client stays closed before we look whether the link is still up. */
        const val PRESENCE_WAIT_MS = 2_000L
    }
}
