package com.example.linxlogger.wear

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.data.ColorRamp
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingTimelineComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Base for LinxLogger's complications. Answers only when asked (after GlucoseListener's update request, or when the
 * watch face first shows it) — no periodic updates, no running process. A current value is valid until reading
 * time + 15 min; a timeline entry switches it to "--" after that, so nothing looks current without new data.
 *
 * **The gauges ([keepsLast]) never expire** (2026-12-17): on the Galaxy face runtime a slot that went to "--" (its
 * "no data" Condition branch) and back to a value stopped drawing for good — the value and the average stayed blank
 * until the face was reinstalled, probably the "glucose sometimes empty" the user saw after a gap. So they keep the
 * last value; the LinxLogger face shows how old it is with [StatusComplication]'s picture (veil, age tag, reason).
 */
abstract class GlucoseDataSource : SuspendingTimelineComplicationDataSourceService() {
    /** The complication type this source supports (one per source, as declared in the manifest). */
    abstract val type: ComplicationType

    /** Content for a fresh reading, or null when this particular number isn't available (⇒ "--"). */
    abstract fun current(d: WatchData): ComplicationData?

    /** "--" in this source's type. */
    abstract fun noData(): ComplicationData

    abstract fun preview(): ComplicationData

    /** Keep the last value however old (no 15-min "--"); see the class comment. */
    open val keepsLast: Boolean = false

    override fun getPreviewData(type: ComplicationType): ComplicationData? = if (type == this.type) preview() else null

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        if (request.complicationType != type) return null
        val d = GlucoseStore.load(this)
        if (keepsLast) return ComplicationDataTimeline((if (d.hasReading) current(d) else null) ?: noData(), emptyList())
        val content = (if (d.isFresh(System.currentTimeMillis())) current(d) else null)
            ?: return ComplicationDataTimeline(noData(), emptyList())
        val end = Instant.ofEpochMilli(d.validUntilMillis)
        val expired = TimelineEntry(TimeInterval(end, end.plus(3650, ChronoUnit.DAYS)), noData())
        return ComplicationDataTimeline(content, listOf(expired))
    }

    protected fun text(s: String): ComplicationText = PlainComplicationText.Builder(s).build()

    protected fun shortText(s: String, description: String) = ShortTextComplicationData.Builder(text(s), text(description)).build()

    protected fun gauge(g: Gauge, value: Double, label: String, description: String) =
        RangedValueComplicationData.Builder(g.clamp(value), g.min, g.max, text(description))
            .setText(text(label))
            .setColorRamp(ColorRamp(g.colours, false))
            .build()

    /**
     * Empty arc + "--". The value sits at [at] (default: the minimum) — the LinxLogger watch face treats a value
     * below minimum + 0.01 as no data.
     */
    protected fun gaugeNoData(g: Gauge, description: String, at: Float = g.min) =
        RangedValueComplicationData.Builder(at, g.min, g.max, text(description)).setText(text(WatchData.NO_DATA))
            .setColorRamp(ColorRamp(g.colours, false)).build()

    companion object {
        /** "--" while readings come in sits this far above a gauge's minimum (the face's "no data" test is < min + 0.01). */
        const val UNAVAILABLE_ABOVE_MIN = 0.02f

        /** Every LinxLogger complication — GlucoseListener refreshes all of them on a new message. */
        val ALL = listOf(
            GlucoseComplication::class.java, GlucoseGaugeComplication::class.java, ChangeComplication::class.java,
            TirComplication::class.java, AverageComplication::class.java, AgeComplication::class.java,
            SparklineComplication::class.java, GraphComplication::class.java, StatusComplication::class.java,
        )

        fun requestUpdateAll(context: Context) = ALL.forEach {
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll()
        }
    }
}

/** "6.8↗" — short text (the first, minimal complication). */
class GlucoseComplication : GlucoseDataSource() {
    override val type = ComplicationType.SHORT_TEXT
    override fun current(d: WatchData) = shortText(d.text!!, "Glucose ${d.text} mmol/L")
    override fun noData() = shortText(WatchData.NO_DATA, "No current glucose reading")
    override fun preview() = shortText("6.8↗", "Glucose")
}

/** Glucose on a 2–15 mmol/L arc in the range colours, "6.8↗" inside. Keeps the last value (see [GlucoseDataSource]). */
class GlucoseGaugeComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override val keepsLast = true
    override fun current(d: WatchData) = d.mmol?.let { gauge(Gauge.GLUCOSE, it, d.text!!, "Glucose ${d.text} mmol/L") }
    override fun noData() = gaugeNoData(Gauge.GLUCOSE, "No glucose reading")
    override fun preview() = gauge(Gauge.GLUCOSE, 6.8, "6.8↗", "Glucose")
}

/** 15-min change on a −3…+3 arc (0 in the middle), "+0.4" inside. */
class ChangeComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override val keepsLast = true
    // Real changes are kept ≥ −2.9 so "--" before any reading (at the minimum, −3) stays distinct. Not available
    // while readings come in (gap, new sensor) ⇒ "--" at 0, inside the normal range: leaving the face's "no data"
    // branch is what broke the Galaxy runtime (see [GlucoseDataSource]); the pointer then rests on the zero line.
    override fun current(d: WatchData) = d.delta?.let {
        gauge(Gauge.CHANGE, it.coerceAtLeast(-2.9), WatchData.deltaText(it), "Glucose change in 15 minutes ${WatchData.deltaText(it)} mmol/L")
    } ?: gauge(Gauge.CHANGE, 0.0, WatchData.NO_DATA, "No 15-minute change available")
    override fun noData() = gaugeNoData(Gauge.CHANGE, "No 15-minute change available")
    override fun preview() = gauge(Gauge.CHANGE, 0.4, "+0.4", "15-min change")
}

/** Last 24 h in 3.9–10.0 on a 0–100 % arc, "82%" inside (needs ≥ 70 % of the day recorded, like the phone). */
class TirComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override val keepsLast = true
    override fun current(d: WatchData) = d.tirPercent?.let {
        gauge(Gauge.TIR, it.toDouble(), "$it%", "Time in range 3.9 to 10.0, last 24 hours, $it percent")
    } ?: gauge(Gauge.TIR, UNAVAILABLE_ABOVE_MIN.toDouble(), WatchData.NO_DATA, "Time in range not available")
    override fun noData() = gaugeNoData(Gauge.TIR, "Time in range not available")
    override fun preview() = gauge(Gauge.TIR, 82.0, "82%", "Time in range 24 h")
}

/** 24 h average on a 3–10 mmol/L arc, "6.4" inside (needs ≥ 70 % of the day recorded). */
class AverageComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override val keepsLast = true
    // Not available (< 70 % of the day) while readings come in ⇒ "--" just above the minimum, inside the face's normal
    // (grey) branch, not its "no data" one — see [GlucoseDataSource].
    override fun current(d: WatchData) = d.avgMmol?.let {
        gauge(Gauge.AVERAGE, it, WatchData.oneDecimal(it), "Average glucose, last 24 hours, ${WatchData.oneDecimal(it)} mmol/L")
    } ?: gauge(Gauge.AVERAGE, Gauge.AVERAGE.min + UNAVAILABLE_ABOVE_MIN.toDouble(), WatchData.NO_DATA, "Average not available")
    override fun noData() = gaugeNoData(Gauge.AVERAGE, "Average not available")
    override fun preview() = gauge(Gauge.AVERAGE, 6.4, "6.4", "Average 24 h")
}

/**
 * Time since the last reading, "3m" — counted up by the watch itself (no push needed), so it never expires:
 * an old age is the truth. "--" only when nothing was received or monitoring stopped.
 */
class AgeComplication : GlucoseDataSource() {
    override val type = ComplicationType.SHORT_TEXT
    override fun current(d: WatchData) = ageText(d.timeMillis)
    override fun noData() = shortText(WatchData.NO_DATA, "No glucose reading")
    override fun preview() = shortText("3m", "Reading age")

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        if (request.complicationType != type) return null
        val d = GlucoseStore.load(this)
        return ComplicationDataTimeline(if (d.hasReading) ageText(d.timeMillis) else noData(), emptyList())
    }

    private fun ageText(timeMillis: Long): ShortTextComplicationData {
        val age = TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountUpTimeReference(Instant.ofEpochMilli(timeMillis)))
            .setMinimumTimeUnit(TimeUnit.MINUTES)
            .build()
        return ShortTextComplicationData.Builder(age, text("Time since the last glucose reading")).build()
    }
}
