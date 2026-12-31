package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.notes.NoteCategory
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt

/**
 * M22 — Summary on demand (2026-12-30): the numbers behind Stats › Summary and the "Analyse with Claude" text, for the last
 * [SummaryData.days] days (rolling, ending now) and the same length before. Pure and unit-tested; the text is built from
 * these numbers only ([SummaryText], [SummaryShare]). Severe sensor readings are left out, like everywhere in the stats.
 */
object Summary {
    val PERIOD_DAYS = listOf(7, 14, 30, 90)
    const val DEFAULT_DAYS = 14

    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val DAY_MS = 24 * HOUR_MS

    /** An episode lasts at least this long, and ends only after this long back out (consensus 2017/2019). */
    const val EPISODE_MS = 15 * MINUTE_MS
    const val LOW_MMOL = 3.9
    const val VERY_LOW_MMOL = 3.0
    const val HIGH_MMOL = 10.0
    const val VERY_HIGH_MMOL = 13.9

    /** Night for the day/night comparison: 00:00–06:00 local time. */
    const val NIGHT_END_HOUR = 6

    /** After a meal: peak within 3 h, back in range looked for up to 5 h; the window needs 70 % of its readings. */
    const val MEAL_PEAK_MS = 3 * HOUR_MS
    const val MEAL_RETURN_MS = 5 * HOUR_MS
    const val EXERCISE_MS = 6 * HOUR_MS
    const val ALCOHOL_MS = 12 * HOUR_MS
    const val WINDOW_COVERAGE = 0.7

    /** The glucose "at" a note: the closest reading within this window. */
    const val AT_MS = 10 * MINUTE_MS

    /**
     * Everything for [days] days ending [nowMs]: [points] must cover the period before too (2 × [days] days), oldest
     * first or not; [notes] are all notes (those in the current period are used).
     */
    fun compute(points: List<RawPoint>, notes: List<SummaryNote>, nowMs: Long, zone: ZoneId, days: Int): SummaryData {
        val from = nowMs - days * DAY_MS
        val prevFrom = from - days * DAY_MS
        val good = points.asSequence().filter { !it.isSevere }.sortedBy { it.epochMillis }
            .map { it.epochMillis to it.mgdl / MGDL_PER_MMOL }.toList()
        val cur = good.filter { it.first in from until nowMs }
        val prev = good.filter { it.first in prevFrom until from }
        val hourOf = { t: Long -> Instant.ofEpochMilli(t).atZone(zone).hour }
        val night = cur.filter { hourOf(it.first) < NIGHT_END_HOUR }
        val day = cur.filter { hourOf(it.first) >= NIGHT_END_HOUR }
        val periodNotes = notes.filter { it.epochMillis in from until nowMs }.sortedBy { it.epochMillis }
        return SummaryData(
            days = days,
            fromMs = from,
            toMs = nowMs,
            current = numbers(cur, from, nowMs, days >= 14),
            previous = numbers(prev, prevFrom, from, days >= 14),
            night = numbers(night, from, nowMs, false, expectedShare = NIGHT_END_HOUR / 24.0),
            day = numbers(day, from, nowMs, false, expectedShare = 1 - NIGHT_END_HOUR / 24.0),
            hourly = hourly(cur, hourOf),
            lows = episodes(cur) { it < LOW_MMOL },
            veryHighs = episodes(cur) { it > VERY_HIGH_MMOL },
            meals = periodNotes.filter { it.category == NoteCategory.MEAL }.mapNotNull { meal(it, good, hourOf) },
            exercise = periodNotes.filter { it.category == NoteCategory.EXERCISE }.mapNotNull { after(it, good, EXERCISE_MS) },
            alcohol = periodNotes.filter { it.category == NoteCategory.ALCOHOL }.mapNotNull { after(it, good, ALCOHOL_MS) },
            bgChecks = periodNotes.mapNotNull { n -> n.bgMgdl?.let { bgCheck(n, it / MGDL_PER_MMOL, good) } },
            notes = periodNotes.map { NoteAt(it, at(good, it.epochMillis)) },
        )
    }

    /** Mean, SD, CV, GMI and the five bands of [pts] in [fromMs, toMs); [expectedShare] of the minutes should have readings. */
    fun numbers(pts: List<Pair<Long, Double>>, fromMs: Long, toMs: Long, withGmi: Boolean, expectedShare: Double = 1.0): PeriodNumbers {
        val minutes = ((toMs - fromMs) / MINUTE_MS * expectedShare).coerceAtLeast(1.0)
        val coverage = (pts.size / minutes).coerceAtMost(1.0)
        if (pts.isEmpty()) return PeriodNumbers(coverage, 0, null, null, null, null, emptyMap())
        val values = pts.map { it.second }
        val mean = values.average()
        val sd = if (values.size > 1) sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)) else 0.0
        val counts = values.groupingBy { TirBand.of(it) }.eachCount()
        val bands = TirBand.entries.associateWith { (counts[it] ?: 0).toDouble() / values.size }
        val gmi = if (withGmi && coverage >= Averages.MIN_COVERAGE) Variability.gmiPercent(mean * MGDL_PER_MMOL) else null
        return PeriodNumbers(coverage, values.size, mean, sd, sd / mean, gmi, bands)
    }

    /** Per local hour of day: median, share below 3.9 and above 10.0; null for hours with fewer than 30 readings. */
    fun hourly(pts: List<Pair<Long, Double>>, hourOf: (Long) -> Int): List<HourStat?> {
        val byHour = pts.groupBy({ hourOf(it.first) }, { it.second })
        return (0 until 24).map { h ->
            val v = byHour[h]?.sorted() ?: return@map null
            if (v.size < 30) return@map null
            HourStat(h, Agp.percentile(v, 0.5), v.count { it < LOW_MMOL }.toDouble() / v.size, v.count { it > HIGH_MMOL }.toDouble() / v.size)
        }
    }

    /**
     * Runs where [inside] holds for at least [EPISODE_MS]; a run ends once the readings are out for [EPISODE_MS]
     * (shorter dips out don't split it) or at a gap longer than that. Extreme = lowest / highest value in the run.
     */
    fun episodes(pts: List<Pair<Long, Double>>, inside: (Double) -> Boolean): List<Episode> {
        val out = mutableListOf<Episode>()
        var start = -1L; var lastIn = -1L; var prevT = -1L
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        fun close() {
            if (start >= 0 && lastIn - start + MINUTE_MS >= EPISODE_MS) out += Episode(start, lastIn, lo, hi)
            start = -1; lo = Double.MAX_VALUE; hi = -Double.MAX_VALUE
        }
        for ((t, v) in pts) {
            if (start >= 0 && prevT >= 0 && t - prevT > EPISODE_MS) close()
            if (inside(v)) {
                if (start < 0) start = t
                lastIn = t
                if (v < lo) lo = v
                if (v > hi) hi = v
            } else if (start >= 0 && t - lastIn >= EPISODE_MS) {
                close()
            }
            prevT = t
        }
        close()
        return out
    }

    /** The reading closest to [t] within [AT_MS], or null. */
    fun at(pts: List<Pair<Long, Double>>, t: Long): Double? =
        window(pts, t - AT_MS, t + AT_MS).minByOrNull { kotlin.math.abs(it.first - t) }?.second

    private fun window(pts: List<Pair<Long, Double>>, from: Long, to: Long): List<Pair<Long, Double>> {
        var i = pts.binarySearch { it.first.compareTo(from) }.let { if (it < 0) -it - 1 else it }
        val out = mutableListOf<Pair<Long, Double>>()
        while (i < pts.size && pts[i].first <= to) { out += pts[i]; i++ }
        return out
    }

    private fun covered(w: List<Pair<Long, Double>>, lengthMs: Long) = w.size >= lengthMs / MINUTE_MS * WINDOW_COVERAGE

    /** Peak within 3 h of a meal and when the line was back at ≤ 10.0; null without a start value or enough readings. */
    fun meal(n: SummaryNote, pts: List<Pair<Long, Double>>, hourOf: (Long) -> Int): MealResult? {
        val start = at(pts, n.epochMillis) ?: return null
        val w = window(pts, n.epochMillis, n.epochMillis + MEAL_PEAK_MS)
        if (!covered(w, MEAL_PEAK_MS)) return null
        val peak = w.maxBy { it.second }
        val back = if (peak.second <= HIGH_MMOL) 0L else
            window(pts, peak.first, n.epochMillis + MEAL_RETURN_MS).firstOrNull { it.second <= HIGH_MMOL }
                ?.let { it.first - n.epochMillis }
        return MealResult(
            n, MealTime.of(hourOf(n.epochMillis)), start, peak.second,
            (peak.first - n.epochMillis) / MINUTE_MS, back?.let { it / MINUTE_MS },
        )
    }

    /** Lowest value within [lengthMs] after a note (exercise, alcohol) and whether it went below 3.9. */
    fun after(n: SummaryNote, pts: List<Pair<Long, Double>>, lengthMs: Long): AfterResult? {
        val start = at(pts, n.epochMillis) ?: return null
        val w = window(pts, n.epochMillis, n.epochMillis + lengthMs)
        if (!covered(w, lengthMs)) return null
        val low = w.minBy { it.second }
        return AfterResult(n, start, low.second, (low.first - n.epochMillis) / MINUTE_MS, low.second < LOW_MMOL)
    }

    /** Meter vs sensor at a BG check; null without a sensor reading close by. */
    fun bgCheck(n: SummaryNote, meterMmol: Double, pts: List<Pair<Long, Double>>): BgCheckResult? =
        at(pts, n.epochMillis)?.let { BgCheckResult(n, meterMmol, it) }
}

/** A note as the summary needs it. */
data class SummaryNote(val epochMillis: Long, val text: String, val category: NoteCategory?, val bgMgdl: Double?)

/** Numbers of one period; [mean]/[sd]/[cv] null without readings, [gmiPercent] only for ≥ 14 days with ≥ 70 % coverage. */
data class PeriodNumbers(
    val coverage: Double,
    val readings: Int,
    val meanMmol: Double?,
    val sdMmol: Double?,
    val cv: Double?,
    val gmiPercent: Double?,
    /** Share of readings per consensus band. */
    val bands: Map<TirBand, Double>,
) {
    val enough: Boolean get() = coverage >= Averages.MIN_COVERAGE
    fun share(b: TirBand) = bands[b] ?: 0.0
    val inRange: Double get() = share(TirBand.IN_RANGE)
    val below: Double get() = share(TirBand.LOW) + share(TirBand.VERY_LOW)
    val veryLow: Double get() = share(TirBand.VERY_LOW)
    val above: Double get() = share(TirBand.HIGH) + share(TirBand.VERY_HIGH)
    val veryHigh: Double get() = share(TirBand.VERY_HIGH)
}

data class HourStat(val hour: Int, val median: Double, val belowShare: Double, val aboveShare: Double)

/** [startMs]..[endMs] = first and last reading inside; [lowest]/[highest] the extremes. */
data class Episode(val startMs: Long, val endMs: Long, val lowest: Double, val highest: Double) {
    val minutes: Long get() = (endMs - startMs) / Summary.MINUTE_MS + 1
}

enum class MealTime(val label: String) {
    BREAKFAST("Breakfast"), LUNCH("Lunch"), DINNER("Dinner"), NIGHT("Late meal");

    companion object {
        /** By the hour it was eaten: 04–10 breakfast, 11–15 lunch, 16–21 dinner, otherwise late. */
        fun of(hour: Int) = when (hour) {
            in 4..10 -> BREAKFAST
            in 11..15 -> LUNCH
            in 16..21 -> DINNER
            else -> NIGHT
        }
    }
}

/** [backMin]: minutes from the meal until ≤ 10.0 again (0 = never above), null = not within 5 h. */
data class MealResult(
    val note: SummaryNote, val time: MealTime, val start: Double, val peak: Double, val peakAfterMin: Long, val backMin: Long?,
) {
    val rise: Double get() = peak - start
}

data class AfterResult(val note: SummaryNote, val start: Double, val lowest: Double, val lowestAfterMin: Long, val wentLow: Boolean)

data class BgCheckResult(val note: SummaryNote, val meter: Double, val sensor: Double) {
    val diff: Double get() = meter - sensor
}

data class NoteAt(val note: SummaryNote, val glucose: Double?)

data class SummaryData(
    val days: Int,
    val fromMs: Long,
    val toMs: Long,
    val current: PeriodNumbers,
    val previous: PeriodNumbers,
    val night: PeriodNumbers,
    val day: PeriodNumbers,
    val hourly: List<HourStat?>,
    val lows: List<Episode>,
    val veryHighs: List<Episode>,
    val meals: List<MealResult>,
    val exercise: List<AfterResult>,
    val alcohol: List<AfterResult>,
    val bgChecks: List<BgCheckResult>,
    /** Every note in the period with the glucose at its time. */
    val notes: List<NoteAt>,
)
