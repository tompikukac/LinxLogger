package com.example.linxlogger

import com.example.linxlogger.alarm.ActiveAlarm
import com.example.linxlogger.alarm.AlarmAction
import com.example.linxlogger.alarm.AlarmAction.Clear
import com.example.linxlogger.alarm.AlarmAction.Raise
import com.example.linxlogger.alarm.AlarmAction.Update
import com.example.linxlogger.alarm.AlarmEvaluator
import com.example.linxlogger.alarm.AlarmInput
import com.example.linxlogger.alarm.AlarmPoint
import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmState
import com.example.linxlogger.alarm.AlarmText
import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.alarm.AlarmType.FALLING_FAST
import com.example.linxlogger.alarm.AlarmType.HIGH
import com.example.linxlogger.alarm.AlarmType.LOW
import com.example.linxlogger.alarm.AlarmType.RISING_FAST
import com.example.linxlogger.alarm.AlarmType.SIGNAL_LOSS
import com.example.linxlogger.alarm.AlarmType.URGENT_LOW
import com.example.linxlogger.ble.Trend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmEvaluatorTest {

    private val min = 60_000L
    private val t0 = 1_764_800_000_000L

    /** Readings one per minute ending at [t0] + (values.size − 1) min; returns them and "now" = last + 30 s. */
    private fun series(vararg values: Double, severeAt: Set<Int> = emptySet(), startOffset: Int = 100) =
        values.mapIndexed { i, v -> AlarmPoint(t0 + i * min, startOffset + i, v, i in severeAt) }

    private fun nowAfter(points: List<AlarmPoint>, extra: Long = 30_000L) = points.last().epochMillis + extra

    private val all = AlarmSettings(AlarmType.entries.associateWith { AlarmRule.default(it).copy(enabled = true) })
    private val onlyDefaults = AlarmSettings.DEFAULT

    private fun eval(points: List<AlarmPoint>, settings: AlarmSettings = all, state: AlarmState = AlarmState(),
                     now: Long = nowAfter(points), fault: Boolean = false, expecting: Boolean = true) =
        AlarmEvaluator.evaluate(AlarmInput(points, now, fault, expecting), settings, state)

    private fun List<AlarmAction>.raised() = filterIsInstance<Raise>().map { it.type }.toSet()
    private fun List<AlarmAction>.cleared() = filterIsInstance<Clear>().map { it.type }.toSet()

    // --- defaults & settings ---

    @Test fun defaultsOnlyUrgentLowOn() {
        assertTrue(onlyDefaults[URGENT_LOW].enabled)
        AlarmType.entries.filter { it != URGENT_LOW }.forEach { assertFalse(it.name, onlyDefaults[it].enabled) }
        assertEquals(3.0, onlyDefaults[URGENT_LOW].threshold, 0.0)
        assertEquals(3.9, onlyDefaults[LOW].threshold, 0.0)
        assertEquals(13.0, onlyDefaults[HIGH].threshold, 0.0)
        assertEquals(15, onlyDefaults[URGENT_LOW].snoozeMin)
    }

    @Test fun clampKeepsLimitsAndStepGrid() {
        assertEquals(2.2, AlarmRule(true, 1.0, 99).clamped(URGENT_LOW).threshold, 0.0)
        assertEquals(15, AlarmRule(true, 3.0, 99).clamped(URGENT_LOW).snoozeMin)   // urgent low: max 15 min
        assertEquals(3.9, AlarmRule(true, 3.0 + 9 * 0.1, 30).clamped(LOW).threshold, 0.0) // float noise removed
        assertEquals(25.0, AlarmRule(true, 23.0, 30).clamped(SIGNAL_LOSS).threshold, 0.0)
        assertEquals(5, AlarmRule(true, 13.0, 0).clamped(HIGH).snoozeMin)
    }

    // --- thresholds, consecutive readings ---

    @Test fun urgentLowNeedsOneReading() {
        val r = eval(series(4.0, 3.5, 2.9), onlyDefaults)
        assertEquals(setOf(URGENT_LOW), r.actions.raised())
    }

    @Test fun thresholdComparedOnDisplayedValue() {
        // 2.96 is shown as "3.0" → not below 3.0; 2.94 shows "2.9" → below.
        assertTrue(eval(series(2.96), onlyDefaults).actions.isEmpty())
        assertEquals(setOf(URGENT_LOW), eval(series(2.94), onlyDefaults).actions.raised())
    }

    @Test fun lowNeedsTwoReadingsInARow() {
        val low = onlyDefaults.with(URGENT_LOW, AlarmRule.default(URGENT_LOW).copy(enabled = false))
            .with(LOW, AlarmRule.default(LOW).copy(enabled = true))
        assertTrue(eval(series(4.5, 3.7), low).actions.isEmpty())
        assertEquals(setOf(LOW), eval(series(4.5, 3.8, 3.7), low).actions.raised())
        // 3.9 itself is in range.
        assertTrue(eval(series(3.9, 3.9), low).actions.isEmpty())
    }

    @Test fun twoReadingsWithAGapDontCount() {
        val low = AlarmSettings(mapOf(LOW to AlarmRule(true, 3.9, 30)))
        val pts = listOf(AlarmPoint(t0, 100, 3.6, false), AlarmPoint(t0 + 10 * min, 110, 3.6, false))
        assertTrue(eval(pts, low).actions.isEmpty())
    }

    @Test fun highNeedsTwoReadingsAbove() {
        val high = AlarmSettings(mapOf(HIGH to AlarmRule(true, 13.0, 60)))
        assertTrue(eval(series(13.0, 13.0), high).actions.isEmpty())   // 13.0 is not above
        assertEquals(setOf(HIGH), eval(series(13.1, 13.4), high).actions.raised())
    }

    // --- hysteresis ---

    @Test fun lowClearsOnlyPastTheMargin() {
        val low = AlarmSettings(mapOf(LOW to AlarmRule(true, 3.9, 30)))
        val on = eval(series(3.7, 3.6), low)
        assertTrue(LOW in on.state.active)
        // 4.0 is above 3.9 but inside the 0.2 margin: stays on (silent update).
        val mid = eval(series(3.7, 3.6, 4.0), low, on.state)
        assertTrue(LOW in mid.state.active)
        assertEquals(listOf<AlarmAction>(Update(LOW)), mid.actions)
        // 4.1 = threshold + 0.2: cleared.
        val off = eval(series(3.7, 3.6, 4.0, 4.1), low, mid.state)
        assertEquals(setOf(LOW), off.actions.cleared())
        assertTrue(off.state.active.isEmpty())
    }

    @Test fun highClearsOnlyPastTheMargin() {
        val high = AlarmSettings(mapOf(HIGH to AlarmRule(true, 13.0, 60)))
        val on = eval(series(13.5, 13.5), high)
        assertTrue(HIGH in eval(series(13.5, 13.5, 12.9), high, on.state).state.active)
        assertEquals(setOf(HIGH), eval(series(13.5, 13.5, 12.8), high, on.state).actions.cleared())
    }

    // --- urgent low vs low ---

    @Test fun urgentLowReplacesLow() {
        val both = AlarmSettings(mapOf(URGENT_LOW to AlarmRule(true, 3.0, 15), LOW to AlarmRule(true, 3.9, 30)))
        val low = eval(series(3.5, 3.4), both)
        assertEquals(setOf(LOW), low.actions.raised())
        val urgent = eval(series(3.5, 3.4, 2.8), both, low.state)
        assertEquals(setOf(URGENT_LOW), urgent.actions.raised())
        assertEquals(setOf(LOW), urgent.actions.cleared())
        assertEquals(setOf(URGENT_LOW), urgent.state.active.keys)
        // Starting straight at an urgent low: only the urgent one.
        val direct = eval(series(3.2, 2.7), both)
        assertEquals(setOf(URGENT_LOW), direct.actions.raised())
        assertTrue(direct.actions.cleared().isEmpty())
    }

    // --- snooze & re-alert ---

    /** One fresh reading 30 s before [now] (the sensor keeps reporting the same value). */
    private fun freshAt(now: Long, v: Double) = listOf(AlarmPoint(now - 30_000L, ((now - t0) / min).toInt(), v, false))

    @Test fun snoozeSilencesThenRealerts() {
        val now = t0
        val on = eval(freshAt(now, 2.8), onlyDefaults, now = now)
        val snoozed = AlarmEvaluator.snooze(on.state, URGENT_LOW, onlyDefaults, now)
        assertEquals(now + 15 * min, snoozed.active.getValue(URGENT_LOW).snoozedUntilMillis)
        // During the snooze: nothing at all (not even silent updates).
        val during = now + 14 * min
        assertTrue(eval(freshAt(during, 2.8), onlyDefaults, snoozed, now = during).actions.isEmpty())
        // Snooze over and still low: alarm again.
        val over = now + 15 * min
        val again = eval(freshAt(over, 2.8), onlyDefaults, snoozed, now = over)
        assertEquals(listOf<AlarmAction>(Raise(URGENT_LOW, repeat = true)), again.actions)
        assertNull(again.state.active.getValue(URGENT_LOW).snoozedUntilMillis)
        // Recovered during a snooze: cleared, no sound.
        val ok = eval(freshAt(during, 4.5), onlyDefaults, snoozed, now = during)
        assertEquals(listOf<AlarmAction>(Clear(URGENT_LOW)), ok.actions)
    }

    @Test fun snoozeOfInactiveAlarmChangesNothing() {
        assertEquals(AlarmState(), AlarmEvaluator.snooze(AlarmState(), LOW, all, t0))
    }

    @Test fun unattendedAlarmRepeatsEveryFiveMinutes() {
        val state = AlarmState(mapOf(URGENT_LOW to ActiveAlarm(t0, t0)))
        val at4 = eval(freshAt(t0 + 4 * min, 2.8), onlyDefaults, state, now = t0 + 4 * min)
        assertEquals(listOf<AlarmAction>(Update(URGENT_LOW)), at4.actions)
        val at5 = eval(freshAt(t0 + 5 * min, 2.8), onlyDefaults, state, now = t0 + 5 * min)
        assertEquals(listOf<AlarmAction>(Raise(URGENT_LOW, repeat = true)), at5.actions)
    }

    @Test fun disablingClearsAnActiveAlarm() {
        val state = AlarmState(mapOf(URGENT_LOW to ActiveAlarm(t0, t0)))
        val off = AlarmSettings(mapOf(URGENT_LOW to AlarmRule(false, 3.0, 15)))
        val r = eval(series(2.5), off, state)
        assertEquals(setOf(URGENT_LOW), r.actions.cleared())
    }

    // --- unreliable data ---

    @Test fun staleDataNeverRaisesGlucoseAlarms() {
        val pts = series(2.5)
        assertTrue(eval(pts, onlyDefaults, now = pts.last().epochMillis + 6 * min).actions.isEmpty())
    }

    @Test fun staleDataClearsGlucoseAlarms() {
        val pts = series(2.5)
        val on = eval(pts, onlyDefaults)
        val later = eval(pts, onlyDefaults, on.state, now = pts.last().epochMillis + 6 * min)
        assertEquals(setOf(URGENT_LOW), later.actions.cleared())
    }

    @Test fun severeReadingNeverTriggersAndFreezes() {
        assertTrue(eval(series(2.5, severeAt = setOf(0)), onlyDefaults).actions.isEmpty())
        // Sensor fault in the current status: same.
        assertTrue(eval(series(2.5), onlyDefaults, fault = true).actions.isEmpty())
        // An active alarm is neither cleared nor repeated while the value is unreliable.
        val state = AlarmState(mapOf(URGENT_LOW to ActiveAlarm(t0, t0)))
        val frozen = eval(series(2.5, 5.0, severeAt = setOf(1)), onlyDefaults, state, now = t0 + 90_000)
        assertTrue(frozen.actions.none { it is Clear })
        assertTrue(URGENT_LOW in frozen.state.active)
    }

    @Test fun severeReadingBreaksTheRun() {
        val low = AlarmSettings(mapOf(LOW to AlarmRule(true, 3.9, 30)))
        assertTrue(eval(series(3.5, 3.5, 3.5, severeAt = setOf(1)), low).actions.isEmpty())
    }

    @Test fun backfilledLowsDontAlarmOnlyTheLatestCounts() {
        // After a reconnect: an hour-old low episode was backfilled, the latest value is fine.
        val pts = series(2.5, 2.6, 2.7, *DoubleArray(57) { 6.0 })
        assertTrue(eval(pts, all).actions.raised().none { it.isGlucose })
    }

    // --- trend alarms ---

    @Test fun fallingFast() {
        val s = AlarmSettings(mapOf(FALLING_FAST to AlarmRule(true, 0.0, 30), RISING_FAST to AlarmRule(true, 0.0, 30)))
        val falling = series(*DoubleArray(10) { 9.0 - it * 0.25 })
        assertEquals(setOf(FALLING_FAST), eval(falling, s).actions.raised())
        val rising = series(*DoubleArray(10) { 5.0 + it * 0.25 })
        assertEquals(setOf(RISING_FAST), eval(rising, s).actions.raised())
        assertTrue(eval(series(*DoubleArray(10) { 6.0 }), s).actions.isEmpty())
        assertTrue(eval(series(9.0, 8.0), s).actions.isEmpty())   // too few points: unknown
    }

    // --- signal loss ---

    @Test fun signalLossAfterThreshold() {
        val s = AlarmSettings(mapOf(SIGNAL_LOSS to AlarmRule(true, 20.0, 30)))
        val pts = series(6.0)
        val last = pts.last().epochMillis
        assertTrue(eval(pts, s, now = last + 19 * min).actions.isEmpty())
        val lost = eval(pts, s, now = last + 20 * min)
        assertEquals(setOf(SIGNAL_LOSS), lost.actions.raised())
        // A new reading arrives: cleared.
        val back = series(6.0, 6.1)
        assertEquals(setOf(SIGNAL_LOSS), eval(back, s, lost.state, now = back.last().epochMillis + 10_000).actions.cleared())
    }

    @Test fun noSignalLossWhenNotMonitoringOrNoData() {
        val s = AlarmSettings(mapOf(SIGNAL_LOSS to AlarmRule(true, 20.0, 30)))
        val pts = series(6.0)
        assertTrue(eval(pts, s, now = pts.last().epochMillis + 60 * min, expecting = false).actions.isEmpty())
        assertTrue(eval(emptyList(), s, now = t0).actions.isEmpty())
        val state = AlarmState(mapOf(SIGNAL_LOSS to ActiveAlarm(t0, t0)))
        assertEquals(setOf(SIGNAL_LOSS), eval(pts, s, state, now = t0 + 60 * min, expecting = false).actions.cleared())
    }

    // --- texts ---

    @Test fun texts() {
        val p = AlarmPoint(t0, 100, 2.84, false)
        assertEquals("LinxLogger · Urgent low", AlarmText.title(URGENT_LOW))
        assertEquals("2.8 mmol/L ↓ · 2 min ago", AlarmText.text(URGENT_LOW, p, Trend.FALLING, t0 + 2 * min + 5_000))
        assertEquals("2.8 mmol/L · just now", AlarmText.text(URGENT_LOW, p, Trend.UNKNOWN, t0 + 10_000))
        assertEquals("No reading for 23 min", AlarmText.text(SIGNAL_LOSS, p, Trend.UNKNOWN, t0 + 23 * min))
    }
}
