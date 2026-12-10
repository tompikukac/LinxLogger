package com.example.linxlogger.mock

import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.device.CgmDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Persists the running [MockSession] so it continues after a process restart (mock build). */
interface MockStore {
    fun load(): MockSession?
    fun save(session: MockSession)
}

/** What the mock control page shows. */
data class MockInfo(val session: MockSession, val cursor: Int, val linkUp: Boolean, val replaying: Boolean, val injected: Int)

/**
 * The simulated Linx sensor (M19): stores one record per minute (or faster while replaying),
 * holds the "radio link", and tells the simulated Bluetooth stack when a record was stored
 * (→ the F003 tick) or the link went up/down. Pure Kotlin on a [Scheduler] — the app runs it on
 * the main thread, the tests on a fake clock.
 */
class MockCgm(private val scheduler: Scheduler, private val store: MockStore) {

    interface Listener {
        fun onRecordStored(mac: String)
        fun onLinkChanged(mac: String, up: Boolean)
    }

    var session: MockSession = store.load() ?: ScenarioEngine.newSession(Scenario.NORMAL_DAY, seed = 1, speed = 60, sensorIndex = 1, now = scheduler.now())
        .also(store::save)
        private set

    private val listeners = mutableListOf<Listener>()
    private val overrides = mutableMapOf<Int, MockRecord>()
    /** Records already sent once with a broken CRC (BROKEN_RECORDS sends them correctly afterwards). */
    private val corruptedOnce = mutableSetOf<Int>()
    private var lastCursor = session.cursor(scheduler.now())
    private var lastLinkUp = linkUp()

    private val _info = MutableStateFlow(info())
    val info: StateFlow<MockInfo> = _info

    private val step = Runnable { step() }

    init { scheduleStep() }

    val device: CgmDevice get() = CgmDevice(session.mac, session.name)

    fun addListener(l: Listener) { listeners += l }
    fun removeListener(l: Listener) { listeners -= l }

    fun cursor(): Int = session.cursor(scheduler.now())
    fun linkUp(): Boolean = ScenarioEngine.linkUp(session, session.cursor(scheduler.now()))

    /** Stored records with offset ≥ [from], oldest first (as RACP "≥ offset" reports them). The real sensor's records start at offset 1. */
    fun records(from: Int): List<MockRecord> {
        val c = cursor()
        val lo = maxOf(from, 1, c - MAX_REPORT + 1)
        return (lo..c).mapNotNull { o -> overrides[o] ?: ScenarioEngine.record(session, o) }
    }

    fun storedCount(): Int = (1..cursor()).count { o -> overrides[o] != null || ScenarioEngine.record(session, o) != null }

    /** Status octet of the CGM Status characteristic now. */
    fun statusOctet(): Int = ScenarioEngine.statusAt(session, cursor())

    /** BROKEN_RECORDS: break this record's CRC — only the first time it is sent. */
    fun shouldCorrupt(offset: Int): Boolean = ScenarioEngine.corrupt(session, offset) && corruptedOnce.add(offset)

    /** Start [scenario] as a new simulated sensor (new MAC, new session) and return it. */
    fun restart(scenario: Scenario, seed: Int, speed: Int): CgmDevice {
        val old = session.mac
        val wasUp = lastLinkUp
        session = ScenarioEngine.newSession(scenario, seed, speed, sensorIndex = session.sensorIndex % 250 + 1, now = scheduler.now())
        store.save(session)
        overrides.clear()
        corruptedOnce.clear()
        lastCursor = cursor()
        lastLinkUp = linkUp()
        if (wasUp) listeners.toList().forEach { it.onLinkChanged(old, false) }
        if (lastLinkUp) listeners.toList().forEach { it.onLinkChanged(session.mac, true) }
        scheduleStep()
        publish()
        return device
    }

    /** The next record the sensor stores gets this value (and status bits). */
    fun inject(mgdl: Int, status: Int) {
        val next = cursor() + 1
        overrides[next] = MockRecord(next, mgdl.coerceIn(40, 400), status)
        publish()
    }

    private fun step() {
        val c = cursor()
        val up = linkUp()
        if (up != lastLinkUp) {
            lastLinkUp = up
            listeners.toList().forEach { it.onLinkChanged(session.mac, up) }
        }
        if (c > lastCursor) {
            lastCursor = c
            if (up) listeners.toList().forEach { it.onRecordStored(session.mac) }
        }
        publish()
        scheduleStep()
    }

    private fun scheduleStep() {
        scheduler.cancel(step)
        val now = scheduler.now()
        // The tick follows the stored record shortly, like the real sensor's F003.
        val next = session.nextRecordAt(now)?.let { it - now + TICK_AFTER_MS } ?: MAX_STEP_MS
        scheduler.postDelayed(step, next.coerceIn(MIN_STEP_MS, MAX_STEP_MS))
    }

    private fun info() = MockInfo(session, cursor(), linkUp(), session.replaying(scheduler.now()), overrides.keys.count { it > cursor() })

    private fun publish() { _info.value = info() }

    companion object {
        const val TICK_AFTER_MS = 300L
        const val MIN_STEP_MS = 50L
        /** Re-check at least once a minute (link windows, session end). */
        const val MAX_STEP_MS = 60_000L
        /** A RACP report never covers more than this many minutes (the app asks for ≤ 24 h). */
        const val MAX_REPORT = 2 * 24 * 60
    }
}
