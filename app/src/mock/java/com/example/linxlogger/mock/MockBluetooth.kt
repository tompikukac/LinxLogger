package com.example.linxlogger.mock

import com.example.linxlogger.ble.BleConstants
import com.example.linxlogger.ble.BluetoothEnvironment
import com.example.linxlogger.ble.GattClient
import com.example.linxlogger.ble.GattEvents
import com.example.linxlogger.ble.Scheduler

/**
 * The phone's Bluetooth as seen by [com.example.linxlogger.ble.CgmConnection], backed by the
 * simulated sensor (M19): the link is "up" when the scenario says so (as if the Linx app held it),
 * GATT reads return the sensor's characteristics, RACP report requests are answered with 0x2AA7
 * notifications. Everything the real code does runs unchanged — joining, setup, polling, parsing.
 */
class MockBluetoothEnvironment(
    private val cgm: MockCgm,
    private val scheduler: Scheduler,
    /** Like the Android stack: called for every notification before it is delivered (wake lock). */
    private val onNotificationBinder: (String) -> Unit = {},
) : BluetoothEnvironment, MockCgm.Listener {

    private var listener: BluetoothEnvironment.Listener? = null
    private val clients = mutableListOf<MockGattClient>()

    /** Writes to anything but RACP / CCCDs — must stay 0 (never write the Specific Ops CP 0x2AAC). */
    var forbiddenWrites = 0
        private set

    /** Every 0x2AA7 notification sent (tests count duplicates). */
    var measurementNotifications = 0
        private set

    init { cgm.addListener(this) }

    override val isEnabled = true

    override fun isLinkUp(mac: String) = mac.equals(cgm.session.mac, ignoreCase = true) && cgm.linkUp()

    override fun connect(mac: String, events: GattEvents): GattClient =
        MockGattClient(mac, events).also { c ->
            clients += c
            if (isLinkUp(mac)) c.op(CONNECT_MS) { events.onConnected(c) }
            else c.op(FAILED_CONNECT_MS) { c.dead = true; events.onDisconnected(c, 133) }
        }

    override fun setListener(listener: BluetoothEnvironment.Listener?) { this.listener = listener }

    override fun release() {
        listener = null
        cgm.removeListener(this)
    }

    // ── Simulated sensor events ──────────────────────────────────────────

    override fun onRecordStored(mac: String) {
        for (c in clients.filter { it.mac.equals(mac, true) && it.tickListening && it.alive }) {
            onNotificationBinder(BleConstants.LINX_TICK)
            scheduler.post { if (c.alive) c.events.onChanged(c, BleConstants.LINX_TICK, byteArrayOf(0x01, 0x00)) }
        }
    }

    override fun onLinkChanged(mac: String, up: Boolean) {
        if (up) {
            scheduler.post { listener?.onLinkUp(mac) }
        } else {
            for (c in clients.filter { it.mac.equals(mac, true) && it.alive }) {
                c.dead = true
                scheduler.post { if (!c.closed) c.events.onDisconnected(c, LINK_LOSS_STATUS) }
            }
        }
    }

    // ── GATT client ──────────────────────────────────────────────────────

    inner class MockGattClient(val mac: String, val events: GattEvents) : GattClient {
        var closed = false
        var dead = false
        var tickListening = false
        val alive get() = !closed && !dead
        private var busyUntil = 0L

        /** Run [action] [delayMs] after the previous operation finished (one at a time, like GATT). */
        fun op(delayMs: Long = OP_MS, action: () -> Unit) {
            val now = scheduler.now()
            val at = maxOf(now, busyUntil) + delayMs
            busyUntil = at
            scheduler.postDelayed({ if (!closed) action() }, at - now)
        }

        override fun discoverServices(): Boolean {
            op { events.onServicesDiscovered(this, alive, if (alive) 0 else 133) }
            return true
        }

        override fun hasService() = true
        override fun hasCharacteristic(uuid: String) = true

        override fun read(uuid: String) = op {
            if (!alive) return@op
            val s = cgm.session
            val value = when (uuid) {
                BleConstants.CGM_SESSION_START -> MockEncoding.sessionStart(s.startMillis)
                BleConstants.CGM_SESSION_RUN_TIME -> MockEncoding.runTime(s.runTimeHours)
                BleConstants.CGM_STATUS -> MockEncoding.status(cgm.cursor(), cgm.statusOctet())
                BleConstants.CGM_FEATURE -> byteArrayOf(0x41, 0x91.toByte(), 0x01, 0x59)
                else -> null
            }
            events.onRead(this, uuid, value, if (value == null) 2 else 0)
        }

        override fun write(uuid: String, value: ByteArray, label: String) = op {
            if (!alive) return@op
            if (uuid != BleConstants.RECORD_ACCESS_CP) {
                forbiddenWrites++
                events.onWrite(this, uuid, false, 3)   // write not permitted
                return@op
            }
            events.onWrite(this, uuid, true, 0)
            answerRacp(value)
        }

        override fun enableNotifications(uuid: String) = op {
            events.onNotificationsEnabled(this, uuid, alive, if (alive) 0 else 133)
        }

        override fun listenLocally(uuid: String) {
            if (uuid == BleConstants.LINX_TICK) tickListening = true
        }

        override fun afterPending(action: () -> Unit) = op(0) { action() }

        override fun disconnect() { dead = true }

        override fun close() {
            closed = true
            clients -= this
        }

        /** RACP: "report all" (01 01), "report ≥ offset" (01 03 01 lo hi), "count all" (04 01). */
        private fun answerRacp(req: ByteArray) {
            val op = req.getOrNull(0)?.toInt()?.and(0xFF) ?: return
            val operator = req.getOrNull(1)?.toInt()?.and(0xFF)
            val from = when {
                op == 0x01 && operator == 0x01 -> 0
                op == 0x01 && operator == 0x03 && req.size >= 5 && req[2].toInt() == 0x01 ->
                    (req[3].toInt() and 0xFF) or ((req[4].toInt() and 0xFF) shl 8)
                op == 0x04 && operator == 0x01 -> return notifyRacp(MockEncoding.racpCount(cgm.storedCount()))
                else -> return notifyRacp(MockEncoding.racpResponse(op, 0x02))   // op code not supported
            }
            // Like the real sensor (2026-12-10): "≥ 0" is answered with "no records".
            if (operator == 0x03 && from == 0) return notifyRacp(MockEncoding.racpResponse(0x01, 0x06))
            var records = cgm.records(from)
            if (records.isEmpty()) return notifyRacp(MockEncoding.racpResponse(0x01, 0x06))   // no records

            val dup = cgm.session.scenario == Scenario.DUPLICATES
            if (dup) {
                // Already-sent records again, then everything newest first, every chunk twice.
                records = cgm.records(from - 3).take(3) + records.reversed()
            }
            for (chunk in records.chunked(RECORDS_PER_NOTIFICATION)) {
                val bytes = chunk.fold(ByteArray(0)) { acc, r -> acc + MockEncoding.record(r, cgm.shouldCorrupt(r.offset)) }
                repeat(if (dup) 2 else 1) {
                    op(NOTIFY_MS) {
                        if (!alive) return@op
                        measurementNotifications++
                        events.onChanged(this, BleConstants.CGM_MEASUREMENT, bytes)
                    }
                }
            }
            notifyRacp(MockEncoding.racpResponse(0x01, 0x01))   // success
        }

        private fun notifyRacp(bytes: ByteArray) = op(NOTIFY_MS) {
            if (alive) events.onChanged(this, BleConstants.RECORD_ACCESS_CP, bytes)
        }
    }

    companion object {
        const val OP_MS = 20L
        const val NOTIFY_MS = 5L
        const val CONNECT_MS = 50L
        const val FAILED_CONNECT_MS = 1_000L
        /** HCI 0x08 supervision timeout, as seen on real signal drops. */
        const val LINK_LOSS_STATUS = 8
        const val RECORDS_PER_NOTIFICATION = 16
    }
}
