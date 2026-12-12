package com.example.linxlogger.alarm

import com.example.linxlogger.ble.Trend
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Glucose alarms (M11) — pure logic, no Android, fully unit-tested.
 * Secondary to the Linx app's own alarms; everything is labelled "LinxLogger".
 *
 * Thresholds are mmol/L (signal loss: minutes). Low alarms fire *below* the
 * threshold, high *above*, compared on the **displayed** value (1 decimal) like the
 * card colour, so the alarm never disagrees with the number on screen.
 */
enum class AlarmType(
    val label: String,
    val defaultEnabled: Boolean,
    val defaultThreshold: Double,
    val minThreshold: Double,
    val maxThreshold: Double,
    /** 0 = no threshold (trend alarms). */
    val thresholdStep: Double,
    val defaultSnoozeMin: Int,
    val maxSnoozeMin: Int,
    /** Readings in a row needed beyond the threshold before alarming (noise protection). */
    val consecutive: Int,
) {
    URGENT_LOW("Urgent low", true, 3.0, 2.2, 3.5, 0.1, 15, 15, 1),
    LOW("Low", false, 3.9, 3.0, 5.5, 0.1, 30, 120, 2),
    HIGH("High", false, 13.0, 8.0, 22.0, 0.1, 60, 240, 2),
    SIGNAL_LOSS("Signal loss", false, 20.0, 10.0, 120.0, 5.0, 30, 120, 1),
    FALLING_FAST("Falling fast", false, 0.0, 0.0, 0.0, 0.0, 30, 120, 1),
    RISING_FAST("Rising fast", false, 0.0, 0.0, 0.0, 0.0, 30, 120, 1);

    val hasThreshold: Boolean get() = thresholdStep > 0
    val isGlucose: Boolean get() = this == URGENT_LOW || this == LOW || this == HIGH
    val isTrend: Boolean get() = this == FALLING_FAST || this == RISING_FAST

    companion object {
        const val SNOOZE_STEP_MIN = 5
    }
}

data class AlarmRule(
    val enabled: Boolean,
    val threshold: Double,
    val snoozeMin: Int,
    /** M20b-1: also show this alarm on the watch (forwarded by Galaxy Wearable); off by default. */
    val toWatch: Boolean = false,
) {
    /** Actually sent to the watch: only while the alarm itself is on. */
    val sendsToWatch: Boolean get() = enabled && toWatch

    /** Keep values inside the type's limits (threshold on its step grid). */
    fun clamped(type: AlarmType): AlarmRule {
        val t = if (!type.hasThreshold) 0.0
        else (threshold.coerceIn(type.minThreshold, type.maxThreshold) / type.thresholdStep).roundToLong() * type.thresholdStep
        return copy(
            threshold = (t * 10).roundToLong() / 10.0,
            snoozeMin = snoozeMin.coerceIn(AlarmType.SNOOZE_STEP_MIN, type.maxSnoozeMin),
        )
    }

    companion object {
        fun default(type: AlarmType) = AlarmRule(type.defaultEnabled, type.defaultThreshold, type.defaultSnoozeMin)
    }
}

data class AlarmSettings(val rules: Map<AlarmType, AlarmRule> = emptyMap()) {
    operator fun get(type: AlarmType): AlarmRule = rules[type] ?: AlarmRule.default(type)
    fun with(type: AlarmType, rule: AlarmRule) = AlarmSettings(rules + (type to rule.clamped(type)))

    companion object {
        val DEFAULT = AlarmSettings()
    }
}

/** One stored reading as the alarms see it (current session, oldest first). */
data class AlarmPoint(val epochMillis: Long, val timeOffsetMin: Int, val mmol: Double, val severe: Boolean)

/** An alarm that is currently on. */
data class ActiveAlarm(val sinceMillis: Long, val lastAlertMillis: Long, val snoozedUntilMillis: Long? = null)

data class AlarmState(val active: Map<AlarmType, ActiveAlarm> = emptyMap())

data class AlarmInput(
    /** Readings of the current session, oldest first. */
    val points: List<AlarmPoint>,
    val nowMillis: Long,
    /** Sensor reports a severe fault in its current status (value unreliable). */
    val sensorFault: Boolean = false,
    /** Monitoring is on and a sensor session is running (false: user disconnected / session ended). */
    val expectingData: Boolean = true,
)

sealed interface AlarmAction {
    val type: AlarmType
    /** Alert the user (sound/vibration). [repeat]: same episode again (snooze over / unattended). */
    data class Raise(override val type: AlarmType, val repeat: Boolean) : AlarmAction
    /** Still on, not alerting: refresh the shown value silently. */
    data class Update(override val type: AlarmType) : AlarmAction
    data class Clear(override val type: AlarmType) : AlarmAction
}

data class Evaluation(
    val state: AlarmState,
    val actions: List<AlarmAction>,
    val latest: AlarmPoint?,
    val trend: Trend,
)

object AlarmEvaluator {
    /** Newer than this counts as current (same as the grey "stale" card). */
    const val FRESH_MS = 5 * 60_000L
    /** Readings arrive once a minute; two are "in a row" when at most this far apart. */
    const val MAX_GAP_MS = 2 * 60_000L + 30_000L
    /** An alarm clears only once the value is this far back on the safe side (mmol/L). */
    const val HYSTERESIS = 0.2
    /** Not snoozed and still on: alert again this often. */
    const val REPEAT_UNATTENDED_MS = 5 * 60_000L

    /** [trigger]: start an alarm; [release]: end it; neither: unknown, keep as is. */
    private data class Check(val trigger: Boolean, val release: Boolean)
    private val HOLD = Check(trigger = false, release = false)
    private val RELEASE = Check(trigger = false, release = true)

    fun evaluate(input: AlarmInput, settings: AlarmSettings, state: AlarmState): Evaluation {
        val now = input.nowMillis
        val latest = input.points.lastOrNull()
        val trend = trendOf(input)
        val active = state.active.toMutableMap()
        val actions = mutableListOf<AlarmAction>()

        for (type in AlarmType.entries) {
            val rule = settings[type]
            val current = active[type]
            if (!rule.enabled) {
                if (current != null) { active.remove(type); actions += AlarmAction.Clear(type) }
                continue
            }
            val check = check(type, rule, input, trend)
            when {
                current == null -> {
                    // Urgent low already covers low.
                    val superseded = type == AlarmType.LOW && AlarmType.URGENT_LOW in active
                    if (check.trigger && !superseded) {
                        active[type] = ActiveAlarm(now, now)
                        actions += AlarmAction.Raise(type, repeat = false)
                    }
                }
                check.release -> { active.remove(type); actions += AlarmAction.Clear(type) }
                current.snoozedUntilMillis != null -> if (now >= current.snoozedUntilMillis) {
                    active[type] = current.copy(lastAlertMillis = now, snoozedUntilMillis = null)
                    actions += AlarmAction.Raise(type, repeat = true)
                }
                now - current.lastAlertMillis >= REPEAT_UNATTENDED_MS -> {
                    active[type] = current.copy(lastAlertMillis = now)
                    actions += AlarmAction.Raise(type, repeat = true)
                }
                else -> actions += AlarmAction.Update(type)
            }
        }
        // Low was on and it got worse: only the urgent one stays.
        if (AlarmType.URGENT_LOW in active && AlarmType.LOW in active) {
            active.remove(AlarmType.LOW)
            actions.removeAll { it.type == AlarmType.LOW }
            actions += AlarmAction.Clear(AlarmType.LOW)
        }
        return Evaluation(AlarmState(active), actions, latest, trend)
    }

    /** User snoozed (button or swiped the notification away): quiet until the snooze ends. */
    fun snooze(state: AlarmState, type: AlarmType, settings: AlarmSettings, nowMillis: Long): AlarmState {
        val current = state.active[type] ?: return state
        val until = nowMillis + settings[type].snoozeMin * 60_000L
        return AlarmState(state.active + (type to current.copy(snoozedUntilMillis = until)))
    }

    /** Value as displayed (one decimal) — the same number the card and notification show. */
    fun shown(mmol: Double): Double = (mmol * 10).roundToLong() / 10.0

    private fun check(type: AlarmType, rule: AlarmRule, input: AlarmInput, trend: Trend): Check {
        val latest = input.points.lastOrNull()
        if (type == AlarmType.SIGNAL_LOSS) {
            if (!input.expectingData) return RELEASE
            latest ?: return HOLD   // nothing known yet (new sensor warming up, fresh install)
            val lost = input.nowMillis - latest.epochMillis >= (rule.threshold * 60_000).toLong()
            return Check(trigger = lost, release = !lost)
        }
        // Glucose and trend alarms need a current, reliable value; old data ⇒ signal loss instead.
        if (latest == null || input.nowMillis - latest.epochMillis > FRESH_MS) return RELEASE
        if (latest.severe || input.sensorFault) return HOLD
        if (type.isTrend) {
            if (trend == Trend.UNKNOWN) return HOLD
            val on = trend == (if (type == AlarmType.FALLING_FAST) Trend.FALLING_FAST else Trend.RISING_FAST)
            return Check(trigger = on, release = !on)
        }
        val low = type != AlarmType.HIGH
        fun beyond(p: AlarmPoint) = if (low) shown(p.mmol) < rule.threshold else shown(p.mmol) > rule.threshold
        val value = shown(latest.mmol)
        val release = if (low) value >= rule.threshold + HYSTERESIS - 1e-9 else value <= rule.threshold - HYSTERESIS + 1e-9
        val run = lastRun(input.points, type.consecutive)
        return Check(trigger = run != null && run.all(::beyond), release = release)
    }

    /** The last [n] readings if they are reliable and follow each other minute by minute. */
    private fun lastRun(points: List<AlarmPoint>, n: Int): List<AlarmPoint>? {
        if (points.size < n) return null
        val run = points.takeLast(n)
        if (run.any { it.severe }) return null
        if (run.zipWithNext().any { (a, b) -> b.epochMillis - a.epochMillis > MAX_GAP_MS }) return null
        return run
    }

    private fun trendOf(input: AlarmInput): Trend {
        val latest = input.points.lastOrNull() ?: return Trend.UNKNOWN
        if (input.nowMillis - latest.epochMillis > FRESH_MS) return Trend.UNKNOWN
        val recent = input.points.filter { !it.severe && it.timeOffsetMin > latest.timeOffsetMin - Trend.WINDOW_MIN }
        return Trend.from(recent.map { it.timeOffsetMin to it.mmol })
    }
}

/** Alarm notification texts. Pure. */
object AlarmText {
    fun title(type: AlarmType) = "LinxLogger · ${type.label}"

    fun text(type: AlarmType, latest: AlarmPoint?, trend: Trend, nowMillis: Long): String {
        if (latest == null) return "No readings yet"
        val ageMin = ((nowMillis - latest.epochMillis) / 60_000).coerceAtLeast(0)
        if (type == AlarmType.SIGNAL_LOSS) return "No reading for $ageMin min"
        val value = String.format(Locale.US, "%.1f", AlarmEvaluator.shown(latest.mmol))
        val arrow = if (trend == Trend.UNKNOWN) "" else " ${trend.arrow}"
        val age = if (ageMin < 1) "just now" else "$ageMin min ago"
        return "$value mmol/L$arrow · $age"
    }

    /** For the Settings card. */
    fun describe(type: AlarmType): String = when (type) {
        AlarmType.URGENT_LOW -> "Below the threshold — one reading is enough. Loud, also over the lock screen."
        AlarmType.LOW -> "Below the threshold for 2 readings in a row."
        AlarmType.HIGH -> "Above the threshold for 2 readings in a row."
        AlarmType.SIGNAL_LOSS -> "No new reading for this long while monitoring."
        AlarmType.FALLING_FAST -> "Trend ⇊ — dropping about 0.17\u00A0mmol\u2060/\u2060L per minute or faster."
        AlarmType.RISING_FAST -> "Trend ⇈ — rising about 0.17\u00A0mmol\u2060/\u2060L per minute or faster."
    }
}
