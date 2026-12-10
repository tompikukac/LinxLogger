package com.example.linxlogger.mock

import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmParser
import com.example.linxlogger.ble.Trend
import com.example.linxlogger.ui.GlucoseRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Each scenario through the real connection, polling and parsing code (M19): the simulated sensor
 * answers like the Linx CGM, the app side is unchanged. Virtual time, so hours run in milliseconds.
 */
class MockPipelineTest {

    private fun Pipeline.gaps() = CgmParser.findGaps(stored.keys.toList())

    @Test fun normalDayLiveBackfillsThreeHoursThenOneReadingPerMinute() {
        val p = Pipeline(Scenario.NORMAL_DAY).apply { start() }
        assertEquals(BleState.Ready, p.conn.state.value)
        val now = p.cgm.cursor()
        assertEquals(now - 179, p.stored.firstKey())          // first poll: last 3 h
        p.minutes(30)
        assertEquals(p.cgm.cursor(), p.stored.lastKey())       // every new minute arrived
        assertTrue(p.gaps().isEmpty())
        assertEquals(0, p.env.forbiddenWrites)                  // only RACP written, never 0x2AAC
    }

    @Test fun newRecordArrivesWithinSecondsOfBeingStored() {
        val p = Pipeline(Scenario.NORMAL_DAY).apply { start(); minutes(3) }
        val next = p.cgm.cursor() + 1
        val due = p.cgm.session.startMillis + next * 60_000L
        p.run(due - p.clock.now() + 8_000)                      // ≤ 8 s after it is stored
        assertTrue(p.stored.containsKey(next))
    }

    @Test fun replayAt60xFillsTheWholeDayWithoutGaps() {
        val p = Pipeline(Scenario.NORMAL_DAY, speed = 60).apply { start(); minutes(30) }
        assertEquals(0, p.stored.firstKey())
        assertEquals(p.cgm.cursor(), p.stored.lastKey())
        assertTrue(p.stored.size > ScenarioEngine.HISTORY_MIN)
        assertTrue(p.gaps().isEmpty())
        assertFalse(p.cgm.session.replaying(p.clock.now()))
    }

    @Test fun fastChangesShowDoubleArrows() {
        val p = Pipeline(Scenario.FAST_CHANGES).apply { start(); minutes(5) }
        val trends = p.stored.keys.filter { it >= p.stored.firstKey() + 14 }.map { end ->
            Trend.from(p.stored.subMap(end - 14, true, end, true).values.map { it.timeOffsetMin to it.mmol })
        }.toSet()
        assertTrue(Trend.RISING_FAST in trends)
        assertTrue(Trend.FALLING_FAST in trends)
    }

    @Test fun lowsAndHighsStoreEveryBand() {
        val p = Pipeline(Scenario.LOWS_AND_HIGHS).apply { start() }
        assertEquals(GlucoseRange.entries.toSet(), p.stored.values.map { GlucoseRange.of(it.mmol) }.toSet())
    }

    @Test fun gapsSensorSideStayLinkLossIsBackfilled() {
        val p = Pipeline(Scenario.GAPS).apply { start(); minutes(4 * 60) }
        val gaps = p.gaps()
        assertTrue(gaps.isNotEmpty())
        assertTrue("only the sensor's own 20-min gaps remain: $gaps", gaps.all { it.missingMin == 20 })
        assertTrue(p.states.any { it is BleState.WaitingForSensor })   // the link dropped …
        assertEquals(BleState.Ready, p.conn.state.value)                // … and came back
        assertTrue(p.log.lines.value.any { it.contains("Back online after") })
    }

    @Test fun duplicatesAndOutOfOrderAreStoredOnce() {
        val p = Pipeline(Scenario.DUPLICATES).apply { start(); minutes(20) }
        assertTrue("duplicates were sent", p.delivered > p.stored.size)
        assertTrue(p.gaps().isEmpty())
        assertEquals(p.cgm.cursor(), p.stored.lastKey())
    }

    @Test fun brokenRecordsAreNeverStored() {
        val p = Pipeline(Scenario.BROKEN_RECORDS)
        p.start()
        val liveFrom = p.cgm.cursor() + 1
        p.minutes(30)
        assertTrue(p.stored.values.all { it.crcOk })
        assertTrue(p.log.lines.value.any { it.contains("failed CRC") })
        // What happens to them today: a broken record in the middle of an answer (the 3-h backfill)
        // is not asked for again — the poller resumes after the newest good one ⇒ a 1-min gap.
        val gaps = p.gaps()
        assertTrue(gaps.isNotEmpty())
        assertTrue(gaps.all { it.missingMin == 1 && (it.afterOffset + 1) % 11 == 5 && it.afterOffset < liveFrom })
        // Live, a broken record is the only one in its answer ⇒ asked for again and stored.
        val liveBroken = (liveFrom..p.cgm.cursor()).filter { it % 11 == 5 }
        assertTrue(liveBroken.isNotEmpty() && liveBroken.all { it in p.stored })
    }

    @Test fun sensorErrorIsStoredAsSevereAndTheConnectionStays() {
        val p = Pipeline(Scenario.SENSOR_ERROR).apply { start(); minutes(60) }
        assertTrue(p.stored.values.any { it.annunciation.isSevere })
        assertTrue(p.stored.values.any { !it.annunciation.isSevere && it.status and ScenarioEngine.BATTERY_LOW != 0 })
        assertEquals(BleState.Ready, p.conn.state.value)
    }

    @Test fun sessionEndsAfterThirtyMinutes() {
        val p = Pipeline(Scenario.SESSION_ENDED).apply { start(); minutes(25) }
        assertEquals(BleState.Ready, p.conn.state.value)
        p.minutes(10)
        val st = p.conn.state.value
        assertTrue("$st", st is BleState.SessionEnded && !st.stoppedEarly)
    }

    @Test fun sessionStoppedEarlyIsReported() {
        val p = Pipeline(Scenario.SESSION_STOPPED).apply { start(); minutes(35) }
        val st = p.conn.state.value
        assertTrue("$st", st is BleState.SessionEnded && st.stoppedEarly)
    }

    @Test fun injectedReadingIsTheNextOneStored() {
        val p = Pipeline(Scenario.NORMAL_DAY).apply { start() }
        val next = p.cgm.cursor() + 1
        p.cgm.inject(50, ScenarioEngine.SENSOR_MALFUNCTION)
        p.minutes(2)
        assertEquals(50.0, p.stored.getValue(next).mgdl, 0.0)
        assertTrue(p.stored.getValue(next).annunciation.isSevere)
    }

    @Test fun restartIsANewSensorAndTheAppSwitchesToIt() {
        val p = Pipeline(Scenario.NORMAL_DAY).apply { start() }
        val dev = p.cgm.restart(Scenario.LOWS_AND_HIGHS, 2, Speed.LIVE)
        p.stored.clear()
        p.conn.connect(dev.mac)
        p.run(10_000)
        assertEquals(BleState.Ready, p.conn.state.value)
        assertEquals(p.cgm.cursor(), p.stored.lastKey())
        assertEquals(0, p.env.forbiddenWrites)
    }
}
