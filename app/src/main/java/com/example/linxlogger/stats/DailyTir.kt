package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/**
 * The bands of Stats › TIR (user 2026-12-07: the same as the Grafana dashboard) — the phone's
 * 24 h card bands (in range split at 7.8 into in range / mid-high) plus very high > 13.9, both
 * lows merged. Top to bottom. On the displayed value (1 decimal), like [GlucoseRange].
 * The AGP page and the hourly aggregates keep the five consensus bands of [TirBand].
 */
enum class TirRange(val label: String, val range: String) {
    VERY_HIGH("Very high", "> 13.9"),
    HIGH("High", "10.1–13.9"),
    MID_HIGH("Mid-high", "7.9–10.0"),
    IN_RANGE("In range", "3.9–7.8"),
    LOW("Low", "< 3.9");

    companion object {
        fun of(mmol: Double): TirRange {
            val shown = (mmol * 10).roundToLong() / 10.0
            return when {
                shown < 3.9 -> LOW
                shown <= 7.8 -> IN_RANGE
                shown <= 10.0 -> MID_HIGH
                shown <= 13.9 -> HIGH
                else -> VERY_HIGH
            }
        }
    }
}

/** Readings per [TirRange] (index = ordinal). */
data class RangeCounts(val counts: List<Int>) {
    val total: Int get() = counts.sum()
    operator fun get(b: TirRange): Int = counts[b.ordinal]
    operator fun plus(o: RangeCounts) = RangeCounts(counts.zip(o.counts) { a, b -> a + b })

    companion object {
        val ZERO = RangeCounts(List(TirRange.entries.size) { 0 })
        fun of(mmol: List<Double>): RangeCounts {
            val c = mmol.groupingBy { TirRange.of(it) }.eachCount()
            return RangeCounts(TirRange.entries.map { c[it] ?: 0 })
        }
    }
}

/** One local day: readings per band and the share of the day's minutes that has readings. */
data class DayTir(val date: LocalDate, val counts: RangeCounts, val coverage: Double, val today: Boolean) {
    fun share(b: TirRange): Double = if (counts.total == 0) 0.0 else counts[b].toDouble() / counts.total
    /** Share in 3.9–10.0 (in range + mid-high). */
    val target: Double get() = share(TirRange.IN_RANGE) + share(TirRange.MID_HIGH)
}

/** Time in range over [days] local days ending today: totals + one entry per day (oldest first). */
data class TirPeriod(val days: Int, val counts: RangeCounts, val coverage: Double, val perDay: List<DayTir>) {
    fun share(b: TirRange): Double = if (counts.total == 0) 0.0 else counts[b].toDouble() / counts.total
    /** Share in 3.9–10.0 (in range + mid-high). */
    val target: Double get() = share(TirRange.IN_RANGE) + share(TirRange.MID_HIGH)
    /** Share above 10.0 (high + very high). */
    val above: Double get() = share(TirRange.HIGH) + share(TirRange.VERY_HIGH)
}

/**
 * Stats › TIR (M15 item 16, 2026-12-06): five bands ([TirRange], on the displayed value; since 2026-12-07 the dashboard's)
 * per local day, from the raw readings (kept 90 days = the longest period). Severe readings left
 * out. The period = the last [days] calendar days including today (so totals match the bars).
 */
object DailyTir {
    val PERIOD_DAYS = listOf(7, 14, 30, 90)

    fun compute(points: List<RawPoint>, nowMs: Long, zone: ZoneId, days: Int): TirPeriod {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val first = today.minusDays(days - 1L)
        val from = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val byDay = points.asSequence()
            .filter { it.epochMillis in from..nowMs && !it.isSevere }
            .groupBy({ Instant.ofEpochMilli(it.epochMillis).atZone(zone).toLocalDate() }, { it.mgdl / MGDL_PER_MMOL })
        var minutes = 0L
        val perDay = (0 until days).map { i ->
            val d = first.plusDays(i.toLong())
            val start = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = if (d == today) nowMs else d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val dayMin = ((end - start) / 60_000).coerceAtLeast(1)
            minutes += dayMin
            val counts = RangeCounts.of(byDay[d] ?: emptyList())
            DayTir(d, counts, (counts.total.toDouble() / dayMin).coerceAtMost(1.0), d == today)
        }
        val total = perDay.fold(RangeCounts.ZERO) { acc, d -> acc + d.counts }
        return TirPeriod(days, total, (total.total.toDouble() / minutes).coerceAtMost(1.0), perDay)
    }
}
