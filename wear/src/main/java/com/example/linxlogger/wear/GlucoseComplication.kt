package com.example.linxlogger.wear

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.data.ColorRamp
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.data.TimeRange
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
 */
abstract class GlucoseDataSource : SuspendingTimelineComplicationDataSourceService() {
    /** The complication type this source supports (one per source, as declared in the manifest). */
    abstract val type: ComplicationType

    /** Content for a fresh reading, or null when this particular number isn't available (⇒ "--"). */
    abstract fun current(d: WatchData): ComplicationData?

    /** "--" in this source's type. */
    abstract fun noData(): ComplicationData

    abstract fun preview(): ComplicationData

    override fun getPreviewData(type: ComplicationType): ComplicationData? = if (type == this.type) preview() else null

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        if (request.complicationType != type) return null
        val d = GlucoseStore.load(this)
        val content = (if (d.isFresh(System.currentTimeMillis())) current(d) else null)
            ?: return ComplicationDataTimeline(noData(), emptyList())
        val end = Instant.ofEpochMilli(d.validUntilMillis)
        val expired = TimelineEntry(TimeInterval(end, end.plus(3650, ChronoUnit.DAYS)), noData())
        return ComplicationDataTimeline(withValidity(content, TimeRange.before(end)), listOf(expired))
    }

    private fun withValidity(data: ComplicationData, range: TimeRange): ComplicationData = when (data) {
        is ShortTextComplicationData -> ShortTextComplicationData.Builder(data.text, data.contentDescription ?: text(""))
            .setValidTimeRange(range).build()
        is RangedValueComplicationData -> RangedValueComplicationData.Builder(data.value, data.min, data.max, data.contentDescription ?: text(""))
            .apply { data.text?.let { setText(it) }; data.colorRamp?.let { setColorRamp(it) } }
            .setValidTimeRange(range).build()
        is SmallImageComplicationData -> SmallImageComplicationData.Builder(data.smallImage, data.contentDescription ?: text(""))
            .setValidTimeRange(range).build()
        is PhotoImageComplicationData -> PhotoImageComplicationData.Builder(data.photoImage, data.contentDescription ?: text(""))
            .setValidTimeRange(range).build()
        else -> data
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
        RangedValueComplicationData.Builder(at, g.min, g.max, text(description)).setText(text(WatchData.NO_DATA)).build()

    companion object {
        /** Every LinxLogger complication — GlucoseListener refreshes all of them on a new message. */
        val ALL = listOf(
            GlucoseComplication::class.java, GlucoseGaugeComplication::class.java, ChangeComplication::class.java,
            TirComplication::class.java, AverageComplication::class.java, AgeComplication::class.java,
            SparklineComplication::class.java, GraphComplication::class.java,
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

/** Glucose on a 2–15 mmol/L arc in the range colours, "6.8↗" inside. */
class GlucoseGaugeComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override fun current(d: WatchData) = d.mmol?.let { gauge(Gauge.GLUCOSE, it, d.text!!, "Glucose ${d.text} mmol/L") }
    override fun noData() = gaugeNoData(Gauge.GLUCOSE, "No current glucose reading")
    override fun preview() = gauge(Gauge.GLUCOSE, 6.8, "6.8↗", "Glucose")
}

/** 15-min change on a −3…+3 arc (0 in the middle), "+0.4" inside. */
class ChangeComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    // Real changes are kept ≥ −2.9 so "--" (at the minimum, −3) stays distinct: the LinxLogger face (design H) hides
    // its pointer below −2.99 and needs a real 0.0 to show a pointer at zero.
    override fun current(d: WatchData) = d.delta?.let {
        gauge(Gauge.CHANGE, it.coerceAtLeast(-2.9), WatchData.deltaText(it), "Glucose change in 15 minutes ${WatchData.deltaText(it)} mmol/L")
    }
    override fun noData() = gaugeNoData(Gauge.CHANGE, "No 15-minute change available")
    override fun preview() = gauge(Gauge.CHANGE, 0.4, "+0.4", "15-min change")
}

/** Last 24 h in 3.9–10.0 on a 0–100 % arc, "82%" inside (needs ≥ 70 % of the day recorded, like the phone). */
class TirComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override fun current(d: WatchData) = d.tirPercent?.let {
        gauge(Gauge.TIR, it.toDouble(), "$it%", "Time in range 3.9 to 10.0, last 24 hours, $it percent")
    }
    override fun noData() = gaugeNoData(Gauge.TIR, "Time in range not available")
    override fun preview() = gauge(Gauge.TIR, 82.0, "82%", "Time in range 24 h")
}

/** 24 h average on a 3–10 mmol/L arc, "6.4" inside (needs ≥ 70 % of the day recorded). */
class AverageComplication : GlucoseDataSource() {
    override val type = ComplicationType.RANGED_VALUE
    override fun current(d: WatchData) = d.avgMmol?.let {
        gauge(Gauge.AVERAGE, it, WatchData.oneDecimal(it), "Average glucose, last 24 hours, ${WatchData.oneDecimal(it)} mmol/L")
    }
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
