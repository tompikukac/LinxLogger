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
        assertEquals("3 745 readings", SettingsSummary.storage(3745, 0, 0))
        assertEquals("20 160 readings · 1 104 hourly · 30 daily", SettingsSummary.storage(20160, 1104, 30))
    }
}
