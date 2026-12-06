package com.example.linxlogger.ui

import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.alarm.AlarmType
import java.util.Locale

/** One-line summaries for the Settings menu rows (pure, tested). */
object SettingsSummary {

    /** "Urgent low < 3.0 · High > 13.0" or "All off". */
    fun alarms(settings: AlarmSettings): String {
        val on = AlarmType.entries.filter { settings[it].enabled }.map { t ->
            val v = settings[t].threshold
            when {
                t == AlarmType.SIGNAL_LOSS -> "${t.label} ${v.toInt()} min"
                !t.hasThreshold -> t.label
                t == AlarmType.HIGH -> "${t.label} > ${one(v)}"
                else -> "${t.label} < ${one(v)}"
            }
        }
        return if (on.isEmpty()) "All off" else on.joinToString(" · ")
    }

    /** "3 745 readings" (+ the hourly summaries once there are any). */
    fun storage(raw: Int, hourly: Int): String =
        if (hourly > 0) "${grouped(raw)} readings · ${grouped(hourly)} hourly" else "${grouped(raw)} readings"

    private fun one(v: Double) = String.format(Locale.US, "%.1f", v)
    /** Thin no-break space as thousands separator: "3 745". */
    private fun grouped(n: Int) = String.format(Locale.US, "%,d", n).replace(',', ' ')
}
