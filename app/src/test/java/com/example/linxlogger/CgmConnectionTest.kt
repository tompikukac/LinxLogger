package com.example.linxlogger

import com.example.linxlogger.ble.BleConstants
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.BluetoothEnvironment
import com.example.linxlogger.ble.CgmConnection
import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.CgmPoller
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.EventLog
import com.example.linxlogger.ble.GattClient
import com.example.linxlogger.ble.GattEvents
import com.example.linxlogger.ble.Racp
import com.example.linxlogger.ble.SensorPhase
import com.example.linxlogger.ble.ReconnectBackoff
import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.ble.WakeLock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Connection + polling logic against fakes (M14 / T4): join-only, setup, polling, link loss,
 * Bluetooth off/on, session end. Real captured bytes from the sensor where data is involved.
 */
class CgmConnectionTest {

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    // Captured from the sensor (CLAUDE.md / logs): session start 2026-11-25 18:07:38 UTC+1, 360 h.
    private val sessionStartBytes = hex("EA 07 0B 19 12 07 26 04 00 7A 87")
    private val runTimeBytes = hex("68 01 AD 8F")
    private val measurement11777 = hex("0A A0 52 00 01 2E 00 00 EA 75")
    private val sessionStart = CgmParser.parseSessionStart(sessionStartBytes)!!
    private fun statusBytes(offset: Int, status: Int = 0) =
        byteArrayOf((offset and 0xFF).toByte(), (offset shr 8).toByte(), status.toByte(), 0, 0, 0, 0)

    // ── Fakes ────────────────────────────────────────────────────────────

    private class FakeScheduler(var time: Long) : Scheduler {
        private data class Task(val at: Long, val seq: Long, val r: Runnable)
        private val tasks = mutableListOf<Task>()
        private var seq = 0L
        override fun now() = time
        override fun post(task: Runnable) = postDelayed(task, 0)
        override fun postDelayed(task: Runnable, delayMs: Long) { tasks += Task(time + delayMs, seq++, task) }
        override fun cancel(task: Runnable) { tasks.removeAll { it.r === task } }
        /** Run everything due within [ms] (in time order), advancing the clock. */
        fun advance(ms: Long) {
            val end = time + ms
            while (true) {
                val next = tasks.filter { it.at <= end }.minWithOrNull(compareBy({ it.at }, { it.seq })) ?: break
                tasks.remove(next)
                time = maxOf(time, next.at)
                next.r.run()
            }
            time = end
        }
        fun runPending() = advance(0)
    }

    private class FakeWakeLock : WakeLock {
        var held = false
        override fun acquire(maxMs: Long) { held = true }
        override fun release() { held = false }
    }

    private inner class FakeClient(val events: GattEvents) : GattClient {
        val reads = mutableListOf<String>()
        val writes = mutableListOf<Pair<String, ByteArray>>()
        val notified = mutableListOf<String>()
        var closed = false
        var discovered = false
        override fun discoverServices(): Boolean { discovered = true; return true }
        override fun hasService() = true
        override fun hasCharacteristic(uuid: String) = true
        override fun read(uuid: String) { reads += uuid }
        override fun write(uuid: String, value: ByteArray, label: String) { writes += uuid to value }
        override fun enableNotifications(uuid: String) { notified += uuid }
        override fun listenLocally(uuid: String) {}
        override fun afterPending(action: () -> Unit) = scheduler.post { action() }
        override fun disconnect() {}
        override fun close() { closed = true }
        val racpWrites get() = writes.filter { it.first == BleConstants.RECORD_ACCESS_CP }.map { it.second }
    }

    private inner class FakeEnv : BluetoothEnvironment {
        override var isEnabled = true
        var linkUp = false
        val clients = mutableListOf<FakeClient>()
        var events: BluetoothEnvironment.Listener? = null
        override fun isLinkUp(mac: String) = linkUp
        override fun connect(mac: String, events: GattEvents): GattClient = FakeClient(events).also { clients += it }
        override fun setListener(listener: BluetoothEnvironment.Listener?) { events = listener }
        override fun release() { events = null }
    }

    private val mac = "AA:BB:CC:DD:EE:FF"
    private val scheduler = FakeScheduler(sessionStart.epochMillis + 11_780 * 60_000L)
    private val env = FakeEnv()
    private val pollLock = FakeWakeLock()
    private val eventLog = EventLog(logcat = false)
    private val conn = CgmConnection(env, scheduler, FakeWakeLock(), pollLock, eventLog,
        ReconnectBackoff(random = Random(1)))
    private val stored = mutableListOf<CgmRecord>()

    init {
        conn.poller.recordSink = { _, _, records -> stored += records }
    }

    private val client get() = env.clients.last()

    /** Link up, connect, run the whole setup until Ready. */
    private fun connectReady(storedOffset: Int? = null) {
        conn.poller.storedOffsetLookup = { _, done -> done(storedOffset) }
        env.linkUp = true
        conn.connect(mac)
        val c = client
        c.events.onConnected(c)
        c.events.onServicesDiscovered(c, true, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_START, sessionStartBytes, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_RUN_TIME, runTimeBytes, 0)
        c.events.onRead(c, BleConstants.CGM_STATUS, statusBytes(11_780), 0)
        scheduler.runPending()
    }

    // ── Join only ────────────────────────────────────────────────────────

    @Test fun neverConnectsWhileTheLinkIsDown() {
        env.linkUp = false
        conn.connect(mac)
        assertTrue(env.clients.isEmpty())
        assertTrue(conn.state.value is BleState.WaitingForSensor)
        scheduler.advance(30 * 60_000L)   // all fallback checks: still no client of ours
        assertTrue(env.clients.isEmpty())
    }

    @Test fun joinsTwoSecondsAfterTheLinxAppMadeTheLink() {
        env.linkUp = false
        conn.connect(mac)
        env.linkUp = true
        env.events!!.onLinkUp(mac)
        scheduler.advance(1_900)
        assertTrue(env.clients.isEmpty())
        scheduler.advance(200)
        assertEquals(1, env.clients.size)
    }

    @Test fun ignoresLinksToOtherDevices() {
        env.linkUp = false
        conn.connect(mac)
        env.events!!.onLinkUp("11:22:33:44:55:66")
        scheduler.advance(5_000)
        assertTrue(env.clients.isEmpty())
    }

    // ── Setup + polling ──────────────────────────────────────────────────

    @Test fun setupReadsSessionSubscribesAndBecomesReady() {
        connectReady()
        val c = client
        assertTrue(c.discovered)
        assertEquals(listOf(BleConstants.CGM_SESSION_START, BleConstants.CGM_SESSION_RUN_TIME, BleConstants.CGM_STATUS), c.reads.take(3))
        assertEquals(listOf(BleConstants.CGM_MEASUREMENT, BleConstants.RECORD_ACCESS_CP), c.notified)
        assertEquals(BleState.Ready, conn.state.value)
        assertEquals(sessionStart.epochMillis + 360 * 3_600_000L, conn.session.info.value!!.endsAtMillis)
    }

    @Test fun firstPollBackfillsThreeHoursWithoutHistory() {
        connectReady(storedOffset = null)
        assertArrayEquals(Racp.reportFrom(11_780 - 179), client.racpWrites.single())
    }

    @Test fun resumesAfterTheStoredOffset() {
        connectReady(storedOffset = 11_776)
        assertArrayEquals(Racp.reportFrom(11_777), client.racpWrites.single())
    }

    @Test fun onlyRacpIsEverWritten_neverTheSpecificOpsControlPoint() {
        connectReady(storedOffset = 11_776)
        scheduler.advance(10 * 60_000L)
        assertTrue(client.writes.isNotEmpty())
        assertTrue(client.writes.all { it.first == BleConstants.RECORD_ACCESS_CP })
        assertFalse(client.writes.any { it.first == BleConstants.CGM_SPECIFIC_OPS_CP })
    }

    @Test fun recordsAreStoredAndTheNextPollFollowsTheRecordClock() {
        // Live: record 11777 was stored a few seconds ago, we are not behind.
        scheduler.time = sessionStart.epochMillis + 11_777 * 60_000L + 5_000L
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, measurement11777)
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 01"))
        assertEquals(listOf(11_777), stored.map { it.timeOffsetMin })
        assertFalse(pollLock.held)
        // Next record (11778) is due at start + 11778 min; poll 5 s after that, not earlier.
        val due = sessionStart.epochMillis + 11_778 * 60_000L + 5_000L
        scheduler.advance(due - scheduler.time - 1)
        assertEquals(1, c.racpWrites.size)
        scheduler.advance(1)
        assertArrayEquals(Racp.reportFrom(11_778), c.racpWrites.last())
    }

    @Test fun emptyRoundRetriesIn15s() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        scheduler.advance(14_999)
        assertEquals(1, c.racpWrites.size)
        scheduler.advance(1)
        assertEquals(2, c.racpWrites.size)
    }

    @Test fun racpBusyWriteFailureRetriesIn5s() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onWrite(c, BleConstants.RECORD_ACCESS_CP, false, 0xFE)
        assertFalse(pollLock.held)
        scheduler.advance(5_000)
        assertEquals(2, c.racpWrites.size)
    }

    @Test fun linxTickPollsOnlyIfTheLastPollIsOldEnough() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        c.events.onChanged(c, BleConstants.LINX_TICK, byteArrayOf(1))   // < 20 s after the last poll
        assertEquals(1, c.racpWrites.size)
        scheduler.time += 20_000
        c.events.onChanged(c, BleConstants.LINX_TICK, byteArrayOf(1))
        assertEquals(2, c.racpWrites.size)
    }

    // ── Presence check every 10 min (2026-12-21) ─────────────────────────

    private fun setUp(c: FakeClient) {
        c.events.onConnected(c)
        c.events.onServicesDiscovered(c, true, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_START, sessionStartBytes, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_RUN_TIME, runTimeBytes, 0)
        c.events.onRead(c, BleConstants.CGM_STATUS, statusBytes(11_780), 0)
        scheduler.runPending()
    }

    private fun tick() = client.events.onChanged(client, BleConstants.LINX_TICK, byteArrayOf(1))

    @Test fun noPresenceCheckBeforeTenMinutes() {
        connectReady(storedOffset = 11_776)
        client.events.onChanged(client, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        scheduler.time += CgmConnection.PRESENCE_CHECK_MS - 1
        tick()
        assertFalse(client.closed)
    }

    @Test fun linxAppOnTheLink_rejoinsQuietly() {
        connectReady(storedOffset = 11_776)
        val first = client
        first.events.onChanged(first, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        val shown = mutableListOf<BleState>()
        val logBefore = eventLog.lines.value.size
        scheduler.time += CgmConnection.PRESENCE_CHECK_MS
        tick()
        assertTrue(first.closed)
        shown += conn.state.value
        scheduler.advance(CgmConnection.PRESENCE_WAIT_MS)    // link still up ⇒ the Linx app holds it
        assertEquals(2, env.clients.size)
        shown += conn.state.value
        setUp(client)
        shown += conn.state.value
        assertTrue(shown.all { it is BleState.Ready })        // the UI never saw it
        val added = eventLog.lines.value.drop(logBefore)       // the event log only shows the polls
        assertTrue(added.toString(), added.none { it.contains("Connected") || it.contains("Services") ||
            it.contains("CCCD") || it.contains("Setup") || it.contains("Session start") })
        assertTrue(client.racpWrites.isNotEmpty())            // polling again
        assertFalse(client.closed)
    }

    @Test fun linxAppGone_releasesTheLinkAndWaitsForItToReconnect() {
        connectReady(storedOffset = 11_776)
        val first = client
        first.events.onChanged(first, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        scheduler.time += CgmConnection.PRESENCE_CHECK_MS
        tick()
        env.linkUp = false                                     // we were the only client
        scheduler.advance(CgmConnection.PRESENCE_WAIT_MS)
        assertTrue(conn.state.value is BleState.WaitingForSensor)
        assertTrue(eventLog.lines.value.last().contains("released it"))
        scheduler.advance(10 * 60_000L)                        // fallback checks never make the link
        assertEquals(1, env.clients.size)
        env.linkUp = true                                      // the Linx app found the sensor
        env.events!!.onLinkUp(mac)
        scheduler.advance(CgmConnection.JOIN_DELAY_MS)
        assertEquals(2, env.clients.size)
        setUp(client)
        assertTrue(conn.state.value is BleState.Ready)
    }

    @Test fun presenceCheckRunsRightAfterAnRacpRound() {
        connectReady(storedOffset = 11_776)
        scheduler.time += CgmConnection.PRESENCE_CHECK_MS
        assertFalse(client.closed)
        client.events.onChanged(client, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))   // round ends
        assertTrue(client.closed)
    }

    @Test fun noPresenceCheckDuringAnRacpRound() {
        connectReady(storedOffset = 11_776)                    // first poll still waiting for its answer
        scheduler.time += CgmConnection.PRESENCE_CHECK_MS
        tick()
        assertFalse(client.closed)
    }

    @Test fun badCrcRecordsAreDropped() {
        connectReady(storedOffset = 11_776)
        val broken = measurement11777.copyOf().also { it[9] = 0 }
        client.events.onChanged(client, BleConstants.CGM_MEASUREMENT, broken)
        assertTrue(stored.isEmpty())
    }

    /** A 10-byte 2AA7 record for [offset] (82 mg/dL), CRC broken if [broken]. */
    private fun record(offset: Int, broken: Boolean = false): ByteArray {
        val body = byteArrayOf(0x0A, 0xA0.toByte(), 0x52, 0x00, (offset and 0xFF).toByte(), (offset shr 8).toByte(), 0, 0)
        val crc = CgmParser.crcCcitt(body, 0, body.size) xor (if (broken) 0x0101 else 0)
        return body + byteArrayOf((crc and 0xFF).toByte(), (crc shr 8).toByte())
    }

    @Test fun aBrokenRecordInsideAnAnswerIsAskedForAgain() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, record(11_777) + record(11_778, broken = true) + record(11_779))
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 01"))
        assertEquals(listOf(11_777, 11_779), stored.map { it.timeOffsetMin })
        scheduler.advance(CgmPoller.POLL_MIN_MS)
        assertArrayEquals(Racp.reportFrom(11_778), c.racpWrites.last())
        c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, record(11_778) + record(11_779) + record(11_780))
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 01"))
        assertEquals(listOf(11_777, 11_778, 11_779, 11_779, 11_780), stored.map { it.timeOffsetMin }.sorted())
        scheduler.advance(60_000L)
        assertArrayEquals(Racp.reportFrom(11_781), c.racpWrites.last())
    }

    @Test fun aRecordThatStaysBrokenIsGivenUp() {
        connectReady(storedOffset = 11_776)
        val c = client
        repeat(1 + CgmPoller.MAX_HOLE_RETRIES) {
            assertArrayEquals(Racp.reportFrom(11_777), c.racpWrites.last())
            c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, record(11_777, broken = true) + record(11_778))
            c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 01"))
            scheduler.advance(CgmPoller.POLL_MIN_MS)
        }
        assertArrayEquals(Racp.reportFrom(11_779), c.racpWrites.last())
    }

    @Test fun aBrokenOffsetOutsideTheRequestAsksForTheWholeRoundAgain() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, record(11_777) + record(50, broken = true) + record(11_779))
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 01"))
        scheduler.advance(CgmPoller.POLL_MIN_MS)
        assertArrayEquals(Racp.reportFrom(11_777), c.racpWrites.last())
    }

    // ── New sensor: not started, then warming up (captured at the sensor change 2026-12-10) ──

    private val unsetStartBytes = hex("00 00 00 00 00 00 00 00 00 72 18")
    private val newStartBytes = hex("EA 07 0C 0A 13 10 2C 04 00 40 6D")   // 2026-12-10 19:16:44 UTC+1

    @Test fun aSensorWithoutASessionWaitsForTheStartInsteadOfCrashing() {
        conn.poller.storedOffsetLookup = { _, done -> done(null) }
        env.linkUp = true
        conn.connect(mac)
        val c = client
        c.events.onConnected(c)
        c.events.onServicesDiscovered(c, true, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_START, unsetStartBytes, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_RUN_TIME, hex("00 00 00 00"), 0)
        c.events.onRead(c, BleConstants.CGM_STATUS, statusBytes(0), 0)
        scheduler.runPending()
        assertEquals(BleState.SensorNotStarted, conn.state.value)
        assertTrue(c.racpWrites.isEmpty())
        // Stays joined and re-reads the session start every 30 s.
        val readsBefore = c.reads.count { it == BleConstants.CGM_SESSION_START }
        scheduler.advance(CgmConnection.START_CHECK_MS)
        assertEquals(readsBefore + 1, c.reads.count { it == BleConstants.CGM_SESSION_START })
        assertFalse(c.closed)
        assertEquals(1, env.clients.size)
        // The Linx app starts the session ⇒ Ready; the first request comes after the warm-up hour.
        val start = CgmParser.parseSessionStart(newStartBytes)!!.epochMillis
        scheduler.time = start + 60_000L
        c.events.onRead(c, BleConstants.CGM_SESSION_START, newStartBytes, 0)
        scheduler.runPending()
        assertEquals(BleState.Ready, conn.state.value)
        assertTrue(c.racpWrites.isEmpty())
        scheduler.advance(start + SensorPhase.WARM_UP_MS + CgmPoller.POLL_SLACK_MS - scheduler.time)
        assertEquals(BleState.Ready, conn.state.value)   // the 0 h run time read before the start didn't end it
        assertArrayEquals(Racp.reportFrom(1), c.racpWrites.single())
        assertTrue(c.writes.none { it.first == BleConstants.CGM_SPECIFIC_OPS_CP })
    }

    /** Joined a session that started [minAgo] minutes ago, nothing stored for it. */
    private fun connectNewSession(minAgo: Long): Long {
        val start = CgmParser.parseSessionStart(newStartBytes)!!.epochMillis
        scheduler.time = start + minAgo * 60_000L
        conn.poller.storedOffsetLookup = { _, done -> done(null) }
        env.linkUp = true
        conn.connect(mac)
        val c = client
        c.events.onConnected(c)
        c.events.onServicesDiscovered(c, true, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_START, newStartBytes, 0)
        c.events.onRead(c, BleConstants.CGM_SESSION_RUN_TIME, runTimeBytes, 0)
        c.events.onRead(c, BleConstants.CGM_STATUS, statusBytes(minAgo.toInt()), 0)
        scheduler.runPending()
        return start
    }

    @Test fun noRequestsDuringTheWarmUpHourNotEvenOnLinxTicks() {
        val start = connectNewSession(minAgo = 20)
        assertEquals(BleState.Ready, conn.state.value)
        repeat(30) {
            scheduler.advance(60_000L)
            client.events.onChanged(client, BleConstants.LINX_TICK, byteArrayOf(1))
            conn.onWatchdog()
            scheduler.advance(CgmConnection.PRESENCE_WAIT_MS)
            val c = client
            if (!c.discovered) {          // the 10-min presence check rejoined the Linx app's link
                c.events.onConnected(c)
                c.events.onServicesDiscovered(c, true, 0)
                c.events.onRead(c, BleConstants.CGM_SESSION_START, newStartBytes, 0)
                c.events.onRead(c, BleConstants.CGM_SESSION_RUN_TIME, runTimeBytes, 0)
                c.events.onRead(c, BleConstants.CGM_STATUS, statusBytes(50), 0)
                scheduler.runPending()
            }
        }
        assertTrue(env.clients.size > 1)
        assertTrue(env.clients.all { it.racpWrites.isEmpty() })
        assertFalse(pollLock.held)
        scheduler.advance(start + SensorPhase.WARM_UP_MS + CgmPoller.POLL_SLACK_MS - scheduler.time)
        assertArrayEquals(Racp.reportFrom(1), client.racpWrites.single())
    }

    @Test fun afterTheWarmUpWithoutRecordsOncePerMinute() {
        connectNewSession(minAgo = 75)
        val c = client
        assertEquals(1, c.racpWrites.size)
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))   // no records yet
        scheduler.advance(CgmPoller.POLL_RETRY_EMPTY_MS)
        assertEquals(1, c.racpWrites.size)   // not every 15 s
        scheduler.advance(CgmPoller.POLL_INTERVAL_MS - CgmPoller.POLL_RETRY_EMPTY_MS)
        assertEquals(2, c.racpWrites.size)
    }

    @Test fun unreadableSensorBytesNeverThrow() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onRead(c, BleConstants.CGM_SESSION_START, hex("EA 07 0D 20 19 3D 3D 04 00 00 00"), 0)  // month 13
        c.events.onChanged(c, BleConstants.CGM_MEASUREMENT, hex("0A A0"))
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06"))
        assertEquals(BleState.Ready, conn.state.value)
    }

    @Test fun diagnoseCountsThenReportsAllOnlyWithReportRequests() {
        connectNewSession(minAgo = 20)   // in the warm-up: the normal poll is quiet
        val c = client
        conn.poller.diagnose()
        scheduler.runPending()
        assertArrayEquals(Racp.countAll(), c.racpWrites.single())
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("05 00 00 00"))
        assertArrayEquals(Racp.reportAll(), c.racpWrites.last())
        c.events.onChanged(c, BleConstants.RECORD_ACCESS_CP, hex("06 00 01 06"))
        assertTrue(conn.log.lines.value.any { it.contains("holds 0 record(s)") })
        assertTrue(c.writes.all { it.first == BleConstants.RECORD_ACCESS_CP })
        assertFalse(pollLock.held)
    }

    // ── Link loss ────────────────────────────────────────────────────────

    @Test fun linkLossClosesOurClientAndWaitsForTheLinxApp() {
        connectReady(storedOffset = 11_776)
        val c = client
        env.linkUp = false
        c.events.onDisconnected(c, 8)
        assertTrue(c.closed)
        assertTrue(conn.state.value is BleState.WaitingForSensor)
        scheduler.advance(10 * 60_000L)
        assertEquals(1, env.clients.size)   // nothing of ours while the link is down
        env.linkUp = true
        env.events!!.onLinkUp(mac)
        scheduler.advance(2_000)
        assertEquals(2, env.clients.size)
    }

    @Test fun gattError133RejoinsAfterOneSecondIfTheLinkIsUp() {
        connectReady(storedOffset = 11_776)
        val c = client
        c.events.onDisconnected(c, 133)
        scheduler.advance(999)
        assertEquals(1, env.clients.size)
        scheduler.advance(1)
        assertEquals(2, env.clients.size)
    }

    @Test fun lateCallbacksFromAnOldClientAreIgnored() {
        connectReady(storedOffset = 11_776)
        val old = client
        old.events.onDisconnected(old, 133)
        scheduler.advance(1_000)
        assertEquals(2, env.clients.size)
        old.events.onChanged(old, BleConstants.CGM_MEASUREMENT, measurement11777)
        old.events.onConnected(old)
        assertTrue(stored.isEmpty())
        assertTrue(conn.state.value !is BleState.DiscoveringServices)
    }

    @Test fun linkLossAfterTheSessionEndEndsTheSession() {
        connectReady(storedOffset = 11_776)
        scheduler.time = sessionStart.epochMillis + 361 * 3_600_000L
        client.events.onDisconnected(client, 8)
        val st = conn.state.value
        assertTrue(st is BleState.SessionEnded && !st.stoppedEarly)
    }

    @Test fun sessionStoppedStatusEndsTheSession() {
        connectReady(storedOffset = 11_776)
        client.events.onRead(client, BleConstants.CGM_STATUS, statusBytes(11_781, status = 0x01), 0)
        val st = conn.state.value
        assertTrue(st is BleState.SessionEnded && st.stoppedEarly)
        assertTrue(client.closed)
    }

    // ── Bluetooth off/on, user disconnect ────────────────────────────────

    @Test fun bluetoothOffAndOn() {
        connectReady(storedOffset = 11_776)
        env.isEnabled = false
        env.events!!.onBluetoothOff()
        assertEquals(BleState.BluetoothOff, conn.state.value)
        assertTrue(client.closed)
        env.isEnabled = true
        env.events!!.onBluetoothOn()
        assertEquals(BleState.Connecting, conn.state.value)
        scheduler.advance(1_500)
        assertEquals(2, env.clients.size)
    }

    @Test fun userDisconnectStopsEverything() {
        connectReady(storedOffset = 11_776)
        conn.disconnect()
        assertEquals(BleState.Disconnected, conn.state.value)
        assertTrue(client.closed)
        env.events!!.onLinkUp(mac)
        scheduler.advance(60 * 60_000L)
        assertEquals(1, env.clients.size)
        assertEquals(1, client.racpWrites.size)
    }
}
