package com.example.linxlogger.mock

import com.example.linxlogger.ble.CgmConnection
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.EventLog
import com.example.linxlogger.ble.ReconnectBackoff
import com.example.linxlogger.ble.Scheduler
import com.example.linxlogger.ble.WakeLock
import java.util.TreeMap
import kotlin.random.Random

/** Virtual clock: tasks run in time order while [advance] moves time forward. */
class FakeScheduler(var time: Long) : Scheduler {
    private data class Task(val at: Long, val seq: Long, val r: Runnable)
    private val tasks = mutableListOf<Task>()
    private var seq = 0L
    override fun now() = time
    override fun post(task: Runnable) = postDelayed(task, 0)
    override fun postDelayed(task: Runnable, delayMs: Long) { tasks += Task(time + delayMs, seq++, task) }
    override fun cancel(task: Runnable) { tasks.removeAll { it.r === task } }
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
}

class FakeWakeLock : WakeLock {
    override fun acquire(maxMs: Long) = Unit
    override fun release() = Unit
}

class MemStore(var saved: MockSession? = null) : MockStore {
    override fun load() = saved
    override fun save(session: MockSession) { saved = session }
}

/** 2026-12-10 10:00:00 UTC — a fixed start so every run is the same. */
const val T0 = 1_796_896_800_000L

/**
 * The whole BLE pipeline against the simulated sensor: [CgmConnection] + [CgmPoller] + parser,
 * records "stored" in a map keyed by time offset (like the Room primary key: duplicates ignored).
 */
class Pipeline(scenario: Scenario, seed: Int = 1, speed: Int = Speed.LIVE) {
    val clock = FakeScheduler(T0)
    val cgm = MockCgm(clock, MemStore(ScenarioEngine.newSession(scenario, seed, speed, sensorIndex = 1, now = T0)))
    val env = MockBluetoothEnvironment(cgm, clock)
    val log = EventLog(logcat = false)
    val conn = CgmConnection(env, clock, FakeWakeLock(), FakeWakeLock(), log, ReconnectBackoff(random = Random(1)))
    val stored = TreeMap<Int, CgmRecord>()
    var delivered = 0
    val states = mutableListOf<Any>()

    init {
        conn.poller.recordSink = { _, _, records ->
            delivered += records.size
            records.forEach { stored.putIfAbsent(it.timeOffsetMin, it) }
        }
        conn.poller.storedOffsetLookup = { _, done -> done(if (stored.isEmpty()) null else stored.lastKey()) }
    }

    fun start() { conn.connect(cgm.session.mac); run(5_000) }

    /** Advance the clock in 1-s steps, remembering every state the connection went through. */
    fun run(ms: Long) {
        var left = ms
        while (left > 0) {
            val stepMs = minOf(1_000L, left)
            clock.advance(stepMs)
            left -= stepMs
            val st = conn.state.value
            if (states.lastOrNull() != st) states += st
        }
    }

    fun minutes(n: Int) = run(n * 60_000L)
}
