package com.example.linxlogger.mock

import com.example.linxlogger.ble.MGDL_PER_MMOL
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** Test scenarios of the simulated sensor (M19). All periodic, so any live stretch shows them. */
enum class Scenario(val label: String, val description: String) {
    NORMAL_DAY("Normal day", "Slow drift around 5–8 mmol/L with three meal bumps a day."),
    FAST_CHANGES("Fast rise and fall", "Every 2 h a fast rise to 13 and a fast fall to 4.5 — trend arrows ⇈ / ⇊ and the 15-min change."),
    LOWS_AND_HIGHS("Lows and highs", "A 3-h cycle through every band: low 3.5, urgent low 2.6, then up to 14 — alarms and colours."),
    GAPS("Gaps", "Every 2 h the sensor stores nothing for 20 min (missing rows, grey card), later the link drops for 12 min (reconnect + backfill)."),
    DUPLICATES("Duplicates, out of order", "Every answer repeats records and sends them in reverse order — each must be stored once."),
    BROKEN_RECORDS("Broken records (CRC)", "Some records arrive with a wrong checksum — they must be dropped."),
    SENSOR_ERROR("Sensor error", "Every hour 10 min of “sensor malfunction” (value greyed, alarms frozen) and 20 min of “battery low”."),
    SESSION_ENDED("Session ends", "The sensor's 15 days run out 30 min after the start ⇒ “Sensor session ended”."),
    SESSION_STOPPED("Session stopped early", "The sensor reports “session stopped” 30 min after the start."),
}

/** One record as the simulated sensor stores it (the fields of a 0x2AA7 record). */
data class MockRecord(val offset: Int, val mgdl: Int, val status: Int = 0, val calTemp: Int = 0, val warning: Int = 0)

/** Replay speed: [LIVE] = history is there at once, then one record per minute. */
object Speed {
    const val LIVE = 0
    val CHOICES = listOf(LIVE, 10, 60, 360)
    fun label(speed: Int) = if (speed == LIVE) "Live" else "×$speed"
}

/**
 * One simulated sensor session. Records exist at session start + N minutes; while replaying, the
 * sensor "has stored" up to [replayFrom] + elapsed × [speed] minutes, never beyond the real time.
 */
data class MockSession(
    val scenario: Scenario,
    val seed: Int,
    val speed: Int,
    val sensorIndex: Int,
    val startMillis: Long,
    val runTimeHours: Int,
    /** First offset of the replay (the history shown starts here). */
    val replayFrom: Int,
    /** Wall-clock time the scenario was started (replay clock). */
    val startedAt: Long,
    /** SESSION_STOPPED: the sensor stops at this offset. */
    val stopAt: Int? = null,
) {
    val mac: String get() = "02:4D:4F:43:4B:%02X".format(sensorIndex and 0xFF)
    val name: String get() = "LinX-MOCK%02d".format(sensorIndex)
    val endOffset: Int get() = runTimeHours * 60

    /** Newest offset the sensor has stored at [now] (−1 = nothing yet). */
    fun cursor(now: Long): Int {
        val real = floor((now - startMillis) / 60_000.0).toInt()
        val replay = if (speed == Speed.LIVE) real else replayFrom + floor((now - startedAt) * speed / 60_000.0).toInt()
        var c = minOf(real, replay, endOffset - 1)
        stopAt?.let { c = minOf(c, it) }
        return c
    }

    /** When the next record will be stored (null = never: session over / stopped). */
    fun nextRecordAt(now: Long): Long? {
        val next = cursor(now) + 1
        if (next >= endOffset || (stopAt != null && next > stopAt)) return null
        val real = startMillis + next * 60_000L
        val replay = if (speed == Speed.LIVE) real else startedAt + ((next - replayFrom) * 60_000L + speed - 1) / speed
        return maxOf(real, replay, now + 1)
    }

    /** Still replaying the history (not yet at the real time)? */
    fun replaying(now: Long) = speed != Speed.LIVE && cursor(now) < minOf(floor((now - startMillis) / 60_000.0).toInt(), endOffset - 1, stopAt ?: Int.MAX_VALUE)
}

/** Deterministic glucose curves and status bits per scenario (same seed ⇒ same values). */
object ScenarioEngine {
    const val HISTORY_MIN = 24 * 60
    const val RUN_TIME_HOURS = 360
    /** SESSION_ENDED / SESSION_STOPPED: minutes after the start until the end. */
    const val END_AFTER_MIN = 30

    // Status octet bits (CLAUDE.md "Sensor Status Annunciation").
    const val SESSION_STOPPED = 0x01
    const val BATTERY_LOW = 0x02
    const val SENSOR_MALFUNCTION = 0x08

    /** A new session for [scenario] started at [now]: 24 h of history, then live. */
    fun newSession(scenario: Scenario, seed: Int, speed: Int, sensorIndex: Int, now: Long): MockSession {
        val nowSec = now / 1000 * 1000
        val start = when (scenario) {
            // 15 days minus 30 min ago ⇒ ends 30 min from now.
            Scenario.SESSION_ENDED -> nowSec - (RUN_TIME_HOURS * 60L - END_AFTER_MIN) * 60_000L
            else -> nowSec - HISTORY_MIN * 60_000L
        } - 22_000L  // records at a fixed second of the minute, like the real sensor (:38)
        val realNow = ((now - start) / 60_000L).toInt()
        return MockSession(
            scenario, seed, speed, sensorIndex,
            startMillis = start,
            runTimeHours = RUN_TIME_HOURS,
            replayFrom = maxOf(0, realNow - HISTORY_MIN),
            startedAt = now,
            stopAt = if (scenario == Scenario.SESSION_STOPPED) realNow + END_AFTER_MIN else null,
        )
    }

    /** The record the sensor stores at [offset], or null if it stores none (sensor-side gap). */
    fun record(s: MockSession, offset: Int): MockRecord? {
        if (offset < 0) return null
        if (s.scenario == Scenario.GAPS && offset % 120 in 30..49) return null
        val mmol = mmol(s.scenario, s.seed, offset).coerceIn(2.2, 22.2)
        return MockRecord(offset, (mmol * MGDL_PER_MMOL).roundToInt(), status = statusAt(s, offset))
    }

    /** Status octet at [offset] (records and CGM Status). */
    fun statusAt(s: MockSession, offset: Int): Int {
        var st = 0
        if (s.scenario == Scenario.SENSOR_ERROR) {
            val p = offset % 60
            if (p in 40..49) st = st or SENSOR_MALFUNCTION
            if (p in 0..19) st = st or BATTERY_LOW
        }
        if (s.stopAt != null && offset >= s.stopAt) st = st or SESSION_STOPPED
        return st
    }

    /** GAPS: the radio link drops for 12 min every 2 h (the sensor keeps storing). */
    fun linkUp(s: MockSession, offset: Int) = !(s.scenario == Scenario.GAPS && offset % 120 in 80..91)

    /** BROKEN_RECORDS: which records arrive with a wrong CRC (the first time they are sent). */
    fun corrupt(s: MockSession, offset: Int) = s.scenario == Scenario.BROKEN_RECORDS && offset % 11 == 5

    fun mmol(scenario: Scenario, seed: Int, o: Int): Double = when (scenario) {
        Scenario.FAST_CHANGES -> keyframes(o % 120, FAST) + jitter(seed, o, 0.03)
        Scenario.LOWS_AND_HIGHS -> keyframes(o % 180, LOWS_HIGHS) + jitter(seed, o, 0.03)
        else -> normalDay(seed, o)
    }

    // Minute in cycle → mmol/L, linear in between. FAST: rise 0.23/min (⇈), fall 0.28/min (⇊).
    private val FAST = listOf(0 to 6.0, 30 to 6.0, 60 to 13.0, 75 to 13.0, 105 to 4.5, 120 to 6.0)
    private val LOWS_HIGHS = listOf(0 to 6.0, 25 to 3.5, 40 to 3.5, 55 to 2.6, 70 to 2.6, 90 to 6.0, 115 to 10.5, 130 to 14.0, 150 to 14.0, 180 to 6.0)

    private fun keyframes(t: Int, k: List<Pair<Int, Double>>): Double {
        val i = k.indexOfLast { it.first <= t }
        if (i == k.lastIndex) return k.last().second
        val (t0, v0) = k[i]; val (t1, v1) = k[i + 1]
        return v0 + (v1 - v0) * (t - t0) / (t1 - t0)
    }

    private fun normalDay(seed: Int, o: Int): Double {
        val day = o % 1440
        var v = 6.0 + 0.8 * valueNoise(seed, o, 90)
        for ((i, meal) in listOf(8 * 60, 13 * 60, 19 * 60).withIndex()) {
            val t = (day - meal).toDouble()
            if (t > 0) {
                val amp = 1.6 + 0.8 * hash01(seed, 100_000 + (o / 1440) * 3 + i)
                v += amp * (t / 45.0) * exp(1 - t / 45.0)   // peak 45 min after the meal
            }
        }
        return v + jitter(seed, o, 0.05)
    }

    private fun jitter(seed: Int, o: Int, amp: Double) = (hash01(seed, o) * 2 - 1) * amp

    /** Smooth noise in −1…1 over [period] minutes. */
    private fun valueNoise(seed: Int, o: Int, period: Int): Double {
        val i = o / period
        val f = (o % period).toDouble() / period
        val s = f * f * (3 - 2 * f)
        val a = hash01(seed, 1_000_000 + i) * 2 - 1
        val b = hash01(seed, 1_000_000 + i + 1) * 2 - 1
        return a + (b - a) * s
    }

    /** SplitMix64 hash of (seed, n) → 0…1. */
    private fun hash01(seed: Int, n: Int): Double {
        var z = seed.toLong() * 0x9E3779B97F4A7C15uL.toLong() + n.toLong() * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53).toDouble()
    }
}
