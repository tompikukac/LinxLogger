package com.example.linxlogger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.linxlogger.StorageStats
import com.example.linxlogger.alarm.AlarmSettings
import com.example.linxlogger.ble.BleState
import com.example.linxlogger.ble.CgmRecord
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ble.SessionStart
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.device.CgmDevice
import com.example.linxlogger.power.PowerStatus
import com.example.linxlogger.power.Vendor
import com.example.linxlogger.stats.AverageStat
import com.example.linxlogger.stats.DailyTir
import com.example.linxlogger.stats.GlucoseAverages
import com.example.linxlogger.stats.TimeInRange
import com.example.linxlogger.ui.theme.LinxLoggerTheme
import com.example.linxlogger.ui.theme.OnRange
import com.example.linxlogger.ui.theme.RangeInRange
import java.time.ZoneId
import kotlin.math.sin

/*
 * Android Studio previews with synthetic data (M15 item 17) — no phone, sensor or database
 * needed. Each screen part has a normal and a large-font (1.5×) variant. Sample data only:
 * never real readings, sensor names or addresses.
 */

/** Synthetic readings and stats for the previews. */
private object Sample {
    val now = System.currentTimeMillis()
    private val sessionStart = now - 3 * 24 * 3_600_000L

    /** A gentle wave around 6.5 mmol/L, one reading per minute for the last [hours]. */
    fun mmol(t: Long) = 6.5 + 1.8 * sin(t / 3_600_000.0)

    fun readings(hours: Int = 24): List<GlucoseReading> = (hours * 60 downTo 0).map { m ->
        val t = now - m * 60_000L
        val offset = ((t - sessionStart) / 60_000L).toInt()
        GlucoseReading(CgmRecord(offset, mmol(t) * MGDL_PER_MMOL, 0, 0, 0, true), t)
    }

    val session = SessionInfo(SessionStart(sessionStart), runTimeHours = 360)
    val style = MeasurementStyle(RangeInRange, OnRange, stale = false, ageMin = 0)
    val averages = GlucoseAverages(
        day = AverageStat(6.7, 0.98), night = AverageStat(5.9, 1.0),
        timeInRange = TimeInRange(low = 0.01, mid = 0.80, midHigh = 0.16, high = 0.03), computed = true,
    )
    val glucose = GlucoseUiState(BleState.Ready, readings(), session, 4_300, averages = averages)

    val tir = DailyTir.PERIOD_DAYS.associateWith { days ->
        val points = (0 until 14 * 1440).map { m ->
            val t = now - m * 60_000L
            RawPoint(t, mmol(t) * MGDL_PER_MMOL + (m % 97) * 0.6, 0, "sample")
        }
        DailyTir.compute(points, now, ZoneId.systemDefault(), days)
    }

    val settings = SettingsUiState(
        state = BleState.Ready, device = CgmDevice("00:00:00:00:00:00", "LinX-XXXXXXXXXX"), session = session,
        storage = StorageStats(4_300, 0), alarmSettings = AlarmSettings.DEFAULT, lastReadingMillis = now, logCount = 42,
    )
}

@Composable
private fun Frame(content: @Composable () -> Unit) = LinxLoggerTheme {
    Column(
        Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Preview(name = "Glucose card", widthDp = 360)
@Preview(name = "Glucose card · large font", widthDp = 360, fontScale = 1.5f)
@Composable
private fun GlucoseCardPreview() = Frame { GlucoseCard(Sample.glucose.readings, Sample.session, Sample.style) }

@Preview(name = "Averages + time in range", widthDp = 360)
@Preview(name = "Averages + time in range · large font", widthDp = 360, fontScale = 1.5f)
@Composable
private fun AveragesPreview() = Frame {
    AveragesCard(Sample.averages)
    TimeInRangeCard(Sample.averages)
}

@Preview(name = "Glucose tab", widthDp = 360, heightDp = 1200)
@Composable
private fun GlucoseScreenPreview() = LinxLoggerTheme {
    GlucoseScreen(Sample.glucose, Sample.style, chartHours = 24, onChartHours = {}, viewport = ChartViewport.preset(24), onViewport = {})
}

@Preview(name = "Stats › TIR", widthDp = 360, heightDp = 1100)
@Preview(name = "Stats › TIR · large font", widthDp = 360, heightDp = 1400, fontScale = 1.5f)
@Composable
private fun TirPreview() = LinxLoggerTheme { TirScreen(Sample.tir, 14, {}) }

@Preview(name = "Settings", widthDp = 360, heightDp = 900)
@Preview(name = "Settings · large font", widthDp = 360, heightDp = 1100, fontScale = 1.5f)
@Composable
private fun SettingsPreview() = LinxLoggerTheme {
    SettingsScreen(
        sensor = { SensorSection(Sample.settings, {}, {}, {}, {}) },
        ui = Sample.settings,
        powerStatus = PowerStatus(Vendor.OTHER, ignoringBatteryOptimizations = true, backgroundRestricted = false),
        alarmPermissions = AlarmPermissions(notifications = true, fullScreen = true),
        onOpen = {},
    )
}

@Preview(name = "Explanation card", widthDp = 360)
@Composable
private fun ExplainPreview() = Frame {
    ExplainCard("Lower CV = more stable glucose, even with the same average.", "Details …")
}
