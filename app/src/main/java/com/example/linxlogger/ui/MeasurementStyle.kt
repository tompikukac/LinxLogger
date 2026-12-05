package com.example.linxlogger.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.example.linxlogger.ble.GlucoseReading
import com.example.linxlogger.ble.SessionInfo
import com.example.linxlogger.ui.theme.OnRange
import com.example.linxlogger.ui.theme.OnRangeAlarming
import com.example.linxlogger.ui.theme.RangeUpper
import com.example.linxlogger.ui.theme.OnStale
import com.example.linxlogger.ui.theme.RangeHigh
import com.example.linxlogger.ui.theme.RangeInRange
import com.example.linxlogger.ui.theme.RangeLow
import com.example.linxlogger.ui.theme.RangeStale
import com.example.linxlogger.ui.theme.RangeVeryHigh
import com.example.linxlogger.ui.theme.RangeVeryLow
import kotlinx.coroutines.delay

/** Readings older than this count as stale (same threshold as the notification). */
private const val STALE_AFTER_MIN = 5L

/**
 * Colour of the current measurement, shared by the value card and the top bar.
 * [container]/[content] are null while there is no reading (callers use their default).
 */
data class MeasurementStyle(
    val container: Color?,
    val content: Color?,
    val stale: Boolean,
    /** Minutes since the latest reading, or null without one. */
    val ageMin: Long?,
)

fun rangeColor(mmol: Double): Color = rangeColor(GlucoseRange.of(mmol))

/** Text on a range colour: dark on the pastels, white on the alarming red. */
fun onRangeColor(range: GlucoseRange): Color = if (range == GlucoseRange.VERY_HIGH) OnRangeAlarming else OnRange

fun rangeColor(range: GlucoseRange): Color = when (range) {
    GlucoseRange.VERY_LOW -> RangeVeryLow
    GlucoseRange.LOW -> RangeLow
    GlucoseRange.IN_RANGE -> RangeInRange
    GlucoseRange.UPPER -> RangeUpper
    GlucoseRange.HIGH -> RangeHigh
    GlucoseRange.VERY_HIGH -> RangeVeryHigh
}

/** Re-evaluated every 15 s so "x min ago" and the stale grey switch on time. */
@Composable
fun rememberMeasurementStyle(readings: List<GlucoseReading>, session: SessionInfo?): MeasurementStyle {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(15_000); now = System.currentTimeMillis() }
    }
    val latest = readings.lastOrNull() ?: return MeasurementStyle(null, null, stale = false, ageMin = null)
    val ageMin = ((now - latest.epochMillis) / 60_000).coerceAtLeast(0)
    val stale = ageMin > STALE_AFTER_MIN
    // A severe sensor condition makes the value unreliable: grey, like stale data.
    val severe = latest.record.annunciation.isSevere || session?.status?.isSevere == true
    return if (stale || severe) MeasurementStyle(RangeStale, OnStale, stale, ageMin)
    else MeasurementStyle(rangeColor(latest.mmol), onRangeColor(GlucoseRange.of(latest.mmol)), stale = false, ageMin = ageMin)
}
