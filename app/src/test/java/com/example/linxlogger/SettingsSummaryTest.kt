package com.example.linxlogger

import com.example.linxlogger.alarm.AlarmRule
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import com.example.linxlogger.ui.SettingsSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSummaryTest {

    private fun settings(vararg on: Pair<AlarmType, Double>) = AlarmSettings(
        AlarmType.entries.associateWith { t ->
            val v = on.firstOrNull { it.first == t }
            AlarmRule(enabled = v != null, threshold = v?.second ?: t.defaultThreshold, snoozeMin = t.defaultSnoozeMin)
        }
    )

    @Test fun watchOffByDefault() = assertEquals("Off", SettingsSummary.watch(AlarmSettings()))

    @Test fun watchListsOnlyAlarmsThatAreOn() {
        val s = AlarmSettings()
            .with(AlarmType.URGENT_LOW, AlarmRule.default(AlarmType.URGENT_LOW).copy(toWatch = true))
            .with(AlarmType.LOW, AlarmRule(enabled = true, threshold = 4.0, snoozeMin = 30, toWatch = true))
            .with(AlarmType.HIGH, AlarmRule(enabled = false, threshold = 13.0, snoozeMin = 60, toWatch = true))  // off on the phone
        assertEquals("Urgent low · Low on the watch", SettingsSummary.watch(s))
        assertEquals(false, s[AlarmType.HIGH].sendsToWatch)
        assertEquals(true, s[AlarmType.HIGH].clamped(AlarmType.HIGH).toWatch)   // the choice is kept for when it's switched on
    }

    @Test fun allOff() = assertEquals("All off", SettingsSummary.alarms(settings()))

    @Test fun defaultsShowUrgentLowOnly() =
        assertEquals("Urgent low < 3.0", SettingsSummary.alarms(AlarmSettings()))

    @Test fun thresholdsSignalLossAndTrend() = assertEquals(
        "Urgent low < 3.0 · High > 13.0 · Signal loss 20 min · Falling fast",
        SettingsSummary.alarms(settings(
            AlarmType.URGENT_LOW to 3.0, AlarmType.HIGH to 13.0, AlarmType.SIGNAL_LOSS to 20.0, AlarmType.FALLING_FAST to 0.0,
        ))
    )

    @Test fun storageGroupsThousandsAndHidesEmptyTiers() {
        assertEquals("3 745 readings", SettingsSummary.storage(3745, 0))
        assertEquals("129 600 readings · 1 104 hourly", SettingsSummary.storage(129600, 1104))
    }

    @Test fun pauseSummary() {
        assertEquals("After 7 days without a sensor", SettingsSummary.pause(7, null))
        assertEquals("After 1 day without a sensor", SettingsSummary.pause(1, null))
        assertEquals("Paused — no sensor since 10 Dec", SettingsSummary.pause(7, "10 Dec"))
    }
}
