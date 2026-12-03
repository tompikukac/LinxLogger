package com.example.linxlogger.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

sealed class BleState {
    object Disconnected : BleState()
    object Connecting : BleState()
    object Connected : BleState()
    object DiscoveringServices : BleState()
    object Ready : BleState()
    /** Link lost (not by the user) — Android is auto-reconnecting. */
    object WaitingForSensor : BleState()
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
     * autoConnect=true makes Android reconnect by itself when the sensor comes back,
     * but after some errors (e.g. status 133) the pending connection silently dies.
     * If we're not Ready within [RECONNECT_CHECK_MS], start a fresh connection.
     * (M5 replaces this fixed interval with exponential backoff.)
     */
    private val reconnectCheck = Runnable {
        val mac = currentMac
        if (!userDisconnected && mac != null &&
            _state.value !is BleState.Ready && _state.value !is BleState.Error
        ) {
            addLog("Still not connected after ${RECONNECT_CHECK_MS / 1000}s — retrying")
            openGatt(mac)
        }
    }

    private val _state = MutableStateFlow<BleState>(BleState.Disconnected)
    val state: StateFlow<BleState> = _state

    /** Decoded readings, oldest first, one per minute, max [HISTORY_KEEP]. */
    private val _readings = MutableStateFlow<List<GlucoseReading>>(emptyList())
    val readings: StateFlow<List<GlucoseReading>> = _readings

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    private val _session = MutableStateFlow<SessionInfo?>(null)
    val session: StateFlow<SessionInfo?> = _session

    // ── Session / polling state (main thread only) ───────────────────────
    private var sessionStart: SessionStart? = null
    private var currentOffset: Int? = null          // from CGM Status
    private var runTimeHours: Int? = null
    private var cgmStatus: SensorStatus = SensorStatus.NONE
    private val records = sortedMapOf<Int, CgmRecord>() // keyed by time offset
    private var racpBusy = false
    private var racpRequestedFrom = 0
    private var racpReceived = 0

    private val pollRunnable = Runnable { poll() }
    private val racpTimeout = Runnable {
        addLog("RACP: no response in ${RACP_TIMEOUT_MS / 1000}s, giving up on this round")
        racpBusy = false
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

    fun connect(macAddress: String) {
        if (!bluetoothAdapter.isEnabled) {
            updateState(BleState.Error("Bluetooth is disabled"))
            return
        }
        if (currentMac != null && !currentMac.equals(macAddress, ignoreCase = true)) {
            addLog("Switching sensor → clearing history")
            handler.post { resetSessionData() }
        }
        userDisconnected = false
        currentMac = macAddress
        addLog("Connecting to $macAddress …")
        updateState(BleState.Connecting)
        openGatt(macAddress)
    }

    /** (Re)open the GATT client, closing any previous one first. */
    private fun openGatt(mac: String) {
        handler.post { stopPolling() }
        clearQueue()
        gatt?.close()
        val device = bluetoothAdapter.getRemoteDevice(mac)
        gatt = device.connectGatt(context, true, gattCallback, BluetoothDevice.TRANSPORT_LE)
        armReconnectCheck()
    }

    private fun armReconnectCheck() {
        handler.removeCallbacks(reconnectCheck)
        handler.postDelayed(reconnectCheck, RECONNECT_CHECK_MS)
    }

    fun disconnect() {
        addLog("Disconnecting…")
        userDisconnected = true
        handler.removeCallbacks(reconnectCheck)
        stopPolling()
        clearQueue()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        updateState(BleState.Disconnected)
    }

    private fun resetSessionData() {
        records.clear()
        sessionStart = null
        currentOffset = null
        runTimeHours = null
        cgmStatus = SensorStatus.NONE
        _readings.value = emptyList()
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
    }

    private fun poll() {
        // Watchdog: normally replaced by scheduleNextPoll() when the RACP round ends.
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)

        if (racpBusy) return addLog("RACP: previous request still running, skipping")
        val g = gatt ?: return
        val service = g.getService(UUID.fromString(BleConstants.CGM_SERVICE))
        val racp = service?.getCharacteristic(UUID.fromString(BleConstants.RECORD_ACCESS_CP))
            ?: return addLog("RACP (0x2A52) not found")

        // Refresh sensor status (battery low, malfunction, …) alongside the data.
        service.getCharacteristic(UUID.fromString(BleConstants.CGM_STATUS))?.let { readCharacteristic(it) }

        // First fetch after (re)connect: backfill the last HISTORY_FETCH minutes.
        // Afterwards: only records newer than the newest one we have.
        val from = records.lastKeyOrNull()?.plus(1)
            ?: ((currentOffset ?: 0) - HISTORY_FETCH_MIN + 1).coerceAtLeast(0)

        // Opcode 0x01 Report Stored Records, operator 0x03 ≥, filter 0x01 Time Offset, uint16 LE
        val cmd = byteArrayOf(0x01, 0x03, 0x01, (from and 0xFF).toByte(), (from shr 8).toByte())
        racpBusy = true
        racpRequestedFrom = from
        racpReceived = 0
        handler.postDelayed(racpTimeout, RACP_TIMEOUT_MS)
        writeCharacteristic(racp, cmd, "RACP: records ≥ $from")
    }

    private fun java.util.SortedMap<Int, CgmRecord>.lastKeyOrNull(): Int? = if (isEmpty()) null else lastKey()

    private fun onRacpResponse(v: ByteArray) {
        addLog("RACP: ${describeRacp(v)}")
        if (v.size >= 4 && (v[0].toInt() and 0xFF) == 0x06) {
            handler.removeCallbacks(racpTimeout)
            racpBusy = false
            if ((v[3].toInt() and 0xFF) == 0x01) addLog("RACP: received $racpReceived new record(s)")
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
        val latest = records.lastKeyOrNull()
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
    }

    private fun publishSession() {
        val start = sessionStart ?: return
        _session.value = SessionInfo(start, runTimeHours, cgmStatus)
    }

    private fun onMeasurement(value: ByteArray) {
        val parsed = CgmParser.parseMeasurements(value)
        if (parsed.isEmpty()) return addLog("⇐ 2AA7: unparsed ${value.toHex()}")
        val bad = parsed.count { !it.crcOk }
        if (bad > 0) addLog("✗ 2AA7: $bad record(s) failed CRC, dropped")
        for (r in parsed) if (r.crcOk) records[r.timeOffsetMin] = r
        racpReceived += parsed.size - bad
        while (records.size > HISTORY_KEEP) records.remove(records.firstKey())
        publishReadings()
    }

    private fun publishReadings() {
        val start = sessionStart ?: return
        _readings.value = records.values.map { GlucoseReading(it, it.epochMillis(start)) }
    }

    private fun onSessionStart(s: SessionStart) {
        if (sessionStart != null && sessionStart != s) {
            addLog("New sensor session detected — clearing history")
            records.clear()
        }
        sessionStart = s
        addLog("Session start: ${java.util.Date(s.epochMillis)}")
        publishReadings()
        publishSession()
    }

    // ── GATT callbacks (binder threads → hop to main for data state) ─────

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Ignore late callbacks from a client we already closed/replaced.
            if (gatt !== this@BleManager.gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    addLog("Connected — discovering services…")
                    updateState(BleState.DiscoveringServices)
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    clearQueue()
                    handler.post { stopPolling() }
                    if (userDisconnected) {
                        addLog("Disconnected (status=$status)")
                        updateState(BleState.Disconnected)
                    } else {
                        // Keep the GATT client open: autoConnect reconnects when the sensor is back.
                        // History is kept; the first poll after reconnect backfills the gap.
                        addLog("Link lost (status=$status) — waiting for sensor…")
                        updateState(BleState.WaitingForSensor)
                        armReconnectCheck()
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                updateState(BleState.Error("Service discovery failed: $status"))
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

            // 2. Subscribe to measurements and the RACP response channel.
            char(BleConstants.CGM_MEASUREMENT)?.let { enableCccd(it) }
                ?: return updateState(BleState.Error("CGM Measurement (0x2AA7) not found"))
            char(BleConstants.RECORD_ACCESS_CP)?.let { enableCccd(it) }
                ?: return updateState(BleState.Error("RACP (0x2A52) not found"))

            // 3. Ready → start polling.
            enqueue("ready") {
                addLog("Setup complete ✓ — polling every ${POLL_INTERVAL_MS / 1000}s")
                handler.removeCallbacks(reconnectCheck)
                updateState(BleState.Ready)
                handler.post { startPolling() }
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
        const val RECONNECT_CHECK_MS = 30_000L
        const val RACP_RETRY_MS = 5_000L
        const val RACP_TIMEOUT_MS = 30_000L
        /** Minutes of history to backfill on first connect. */
        const val HISTORY_FETCH_MIN = 180
        /** Max readings kept in memory (24 h at 1/min). Room persistence comes in M8. */
        const val HISTORY_KEEP = 1440
    }
}
