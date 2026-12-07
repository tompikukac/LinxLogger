package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** count / Σ / Σ² of glucose values in mg/dL — merges exactly, so SD works over any period. */
data class Moments(val n: Long, val sum: Double, val sumSq: Double) {
    operator fun plus(o: Moments) = Moments(n + o.n, sum + o.sum, sumSq + o.sumSq)
    val meanMgdl: Double get() = sum / n
    /** Population standard deviation (all readings of the period). */
    val sdMgdl: Double get() = sqrt(max(0.0, sumSq / n - meanMgdl * meanMgdl))
    /** Coefficient of variation in % = SD ÷ mean × 100. */
    val cv: Double get() = sdMgdl / meanMgdl * 100

    companion object {
        val ZERO = Moments(0, 0.0, 0.0)
        fun of(mgdl: List<Double>) = Moments(mgdl.size.toLong(), mgdl.sum(), mgdl.sumOf { it * it })
    }
}

/** One bucket (an hour of raw readings, an hourly or a daily aggregate) starting at [startMillis]. */
data class Bucket(val startMillis: Long, val m: Moments)

/** Traffic light for CV, on the displayed value (1 decimal): < 36 good · 36–40 borderline · > 40 high. */
enum class CvBand {
    GOOD, BORDERLINE, HIGH;

    companion object {
        fun of(cv: Double): CvBand {
            val shown = (cv * 10).roundToLong() / 10.0
            return when {
                shown < Variability.TARGET -> GOOD
                shown <= Variability.BORDER -> BORDERLINE
                else -> HIGH
            }
        }
    }
}

/**
 * Traffic light for SD (mmol/L) on the displayed value (1 decimal): < 2.0 steady · 2.0–3.0 moderate ·
 * > 3.0 large. No consensus target exists — the Grafana dashboard's rule of thumb (2026-12-07).
 */
fun sdBand(sdMmol: Double): CvBand {
    val shown = (sdMmol * 10).roundToLong() / 10.0
    return when {
        shown < 2.0 -> CvBand.GOOD
        shown <= 3.0 -> CvBand.BORDERLINE
        else -> CvBand.HIGH
    }
}

data class PeriodStats(val meanMmol: Double, val sdMmol: Double, val cv: Double, val gmiPercent: Double, val gmiMmolMol: Double)

/** Stats of the last [days] days; [stats] null below [Averages.MIN_COVERAGE]. */
data class PeriodResult(val days: Int, val stats: PeriodStats?, val coverage: Double)

/**
 * One completed local day: its CV and mean (null = < 70 % covered), the pooled CV of the 7 days
 * and the pooled mean of the 14 days ending that day (null = those days < 70 % covered).
 */
data class DayCv(
    val date: LocalDate,
    val cv: Double?,
    val rolling7: Double?,
    val meanMmol: Double? = null,
    val rolling14Mmol: Double? = null,
)

/** GMI of one calendar month; null with fewer than [Variability.MONTH_MIN_DAYS] covered days. */
data class MonthGmi(val month: YearMonth, val gmi: Double?, val meanMmol: Double?, val coveredDays: Int, val current: Boolean)

/** Traffic light for GMI on the displayed value: < 7.0 good · 7.0–8.0 borderline · > 8.0 high. */
fun gmiBand(gmi: Double): CvBand {
    val shown = (gmi * 10).roundToLong() / 10.0
    return when {
        shown < Variability.GMI_TARGET -> CvBand.GOOD
        shown <= Variability.GMI_BORDER -> CvBand.BORDERLINE
        else -> CvBand.HIGH
    }
}

data class VariabilityData(
    val periods: Map<Int, PeriodResult> = emptyMap(),
    /** CV of the last 7 days and of the 7 days before. */
    val thisWeek: Double? = null,
    val lastWeek: Double? = null,
    /** Completed local days, oldest first (up to [Variability.TREND_DAYS]). */
    val trend: List<DayCv> = emptyList(),
    /** Last [Variability.MONTHS] calendar months, oldest first (GMI tab). */
    val months: List<MonthGmi> = emptyList(),
    /** Of the last 90 completed days, how many have ≥ 70 % of their readings. */
    val coveredDays90: Int = 0,
    val computed: Boolean = false,
)

/** Glucose variability (pure, unit-tested): SD, CV, GMI per period, week comparison, daily CV trend. */
object Variability {
    const val TARGET = 36.0
    const val BORDER = 40.0
    val PERIOD_DAYS = listOf(7, 14, 30, 90)
    val TREND_CHOICES = listOf(30, 60, 90)
    const val TREND_DAYS = 90
    /** GMI is only meaningful over ≥ 14 days. */
    const val GMI_MIN_DAYS = 14
    const val GMI_TARGET = 7.0
    const val GMI_BORDER = 8.0
    val GMI_PERIOD_DAYS = listOf(14, 30, 90)
    const val MONTHS = 12
    const val MONTH_MIN_DAYS = 14
    private const val DAY_MS = 24 * 3_600_000L
    private const val MIN_PER_DAY = 1440

    /** How far back the buckets must reach: the trend plus 13 days for its rolling means, and 12 months. */
    fun loadFrom(nowMs: Long, zone: ZoneId): Long {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val trendStart = today.minusDays((TREND_DAYS + 14).toLong())
        val monthStart = today.withDayOfMonth(1).minusMonths((MONTHS - 1).toLong())
        return minOf(trendStart, monthStart).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** GMI (%) → HbA1c in mmol/mol (IFCC). */
    fun percentToMmolMol(percent: Double) = 10.929 * (percent - 2.15)

    /** Mean glucose (mmol/L) that gives [gmiPercent]. */
    fun meanForGmi(gmiPercent: Double) = (gmiPercent - 3.31) / 0.02392 / MGDL_PER_MMOL

    fun gmiPercent(meanMgdl: Double) = 3.31 + 0.02392 * meanMgdl
    fun gmiMmolMol(meanMmol: Double) = 12.71 + 4.70587 * meanMmol

    /** CV of [m] if it covers ≥ 70 % of [minutes]. */
    fun cvIfCovered(m: Moments, minutes: Long): Double? =
        if (m.n > 0 && m.n >= Averages.MIN_COVERAGE * minutes) m.cv else null

    private fun sumIn(buckets: List<Bucket>, from: Long, to: Long): Moments =
        buckets.filter { it.startMillis in from until to }.fold(Moments.ZERO) { a, b -> a + b.m }

    fun period(buckets: List<Bucket>, nowMs: Long, days: Int): PeriodResult {
        val m = sumIn(buckets, nowMs - days * DAY_MS, nowMs + 1)
        val minutes = days.toLong() * MIN_PER_DAY
        val coverage = (m.n.toDouble() / minutes).coerceAtMost(1.0)
        if (m.n == 0L || coverage < Averages.MIN_COVERAGE) return PeriodResult(days, null, coverage)
        val meanMmol = m.meanMgdl / MGDL_PER_MMOL
        return PeriodResult(
            days,
            PeriodStats(meanMmol, m.sdMgdl / MGDL_PER_MMOL, m.cv, gmiPercent(m.meanMgdl), gmiMmolMol(meanMmol)),
            coverage,
        )
    }

    private fun byDay(buckets: List<Bucket>, zone: ZoneId): Map<LocalDate, Moments> =
        buckets.groupBy { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() }
            .mapValues { (_, list) -> list.fold(Moments.ZERO) { a, b -> a + b.m } }

    /** Minutes in a local day (1380 / 1440 / 1500 around DST changes). */
    private fun minutes(d: LocalDate, zone: ZoneId) =
        (d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - d.atStartOfDay(zone).toInstant().toEpochMilli()) / 60_000

    private fun covered(m: Moments, minutes: Long) = m.n > 0 && m.n >= Averages.MIN_COVERAGE * minutes

    /** Daily CV/mean + rolling 7-day CV and 14-day mean for the [days] completed local days before today. */
    fun daily(buckets: List<Bucket>, nowMs: Long, zone: ZoneId, days: Int = TREND_DAYS): List<DayCv> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val byDay = byDay(buckets, zone)
        fun pool(date: LocalDate, n: Long): Pair<Moments, Long> {
            val range = (0 until n).map { date.minusDays(it) }
            return range.fold(Moments.ZERO) { a, d -> a + (byDay[d] ?: Moments.ZERO) } to range.sumOf { minutes(it, zone) }
        }
        return (days downTo 1).map { back ->
            val date = today.minusDays(back.toLong())
            val day = byDay[date] ?: Moments.ZERO
            val (week, weekMin) = pool(date, 7)
            val (two, twoMin) = pool(date, 14)
            DayCv(
                date,
                cv = cvIfCovered(day, minutes(date, zone)),
                rolling7 = cvIfCovered(week, weekMin),
                meanMmol = if (covered(day, minutes(date, zone))) day.meanMgdl / MGDL_PER_MMOL else null,
                rolling14Mmol = if (covered(two, twoMin)) two.meanMgdl / MGDL_PER_MMOL else null,
            )
        }
    }

    /**
     * GMI per calendar month (the last [MONTHS], oldest first) from all its readings; only with
     * ≥ [MONTH_MIN_DAYS] covered days. The running month counts its completed days.
     */
    fun monthly(buckets: List<Bucket>, nowMs: Long, zone: ZoneId): List<MonthGmi> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val byDay = byDay(buckets, zone)
        val thisMonth = YearMonth.from(today)
        return ((MONTHS - 1) downTo 0).map { back ->
            val ym = thisMonth.minusMonths(back.toLong())
            val days = (1..ym.lengthOfMonth()).map { ym.atDay(it) }.filter { it < today }
            val m = days.fold(Moments.ZERO) { a, d -> a + (byDay[d] ?: Moments.ZERO) }
            val coveredDays = days.count { covered(byDay[it] ?: Moments.ZERO, minutes(it, zone)) }
            val ok = coveredDays >= MONTH_MIN_DAYS
            MonthGmi(
                ym,
                gmi = if (ok) gmiPercent(m.meanMgdl) else null,
                meanMmol = if (ok) m.meanMgdl / MGDL_PER_MMOL else null,
                coveredDays = coveredDays,
                current = back == 0,
            )
        }
    }

    fun compute(buckets: List<Bucket>, nowMs: Long, zone: ZoneId): VariabilityData {
        val week = 7 * DAY_MS
        val minutes = 7L * MIN_PER_DAY
        val trend = daily(buckets, nowMs, zone)
        return VariabilityData(
            periods = PERIOD_DAYS.associateWith { period(buckets, nowMs, it) },
            thisWeek = cvIfCovered(sumIn(buckets, nowMs - week, nowMs + 1), minutes),
            lastWeek = cvIfCovered(sumIn(buckets, nowMs - 2 * week, nowMs - week), minutes),
            trend = trend,
            months = monthly(buckets, nowMs, zone),
            coveredDays90 = trend.count { it.meanMmol != null },
            computed = true,
        )
    }
}
