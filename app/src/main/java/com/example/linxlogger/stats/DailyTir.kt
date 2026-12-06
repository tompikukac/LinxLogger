package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.data.TirCounts
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One local day: readings per band and the share of the day's minutes that has readings. */
data class DayTir(val date: LocalDate, val counts: TirCounts, val coverage: Double, val today: Boolean) {
    fun share(b: TirBand): Double = if (counts.total == 0) 0.0 else counts[b].toDouble() / counts.total
}

/** Time in range over [days] local days ending today: totals + one entry per day (oldest first). */
data class TirPeriod(val days: Int, val counts: TirCounts, val coverage: Double, val perDay: List<DayTir>) {
    fun share(b: TirBand): Double = if (counts.total == 0) 0.0 else counts[b].toDouble() / counts.total
}

/**
 * Stats › TIR (M15 item 16, 2026-12-06): five consensus bands ([TirBand], on the displayed value)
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
            val counts = TirCounts.of(byDay[d] ?: emptyList())
            DayTir(d, counts, (counts.total.toDouble() / dayMin).coerceAtMost(1.0), d == today)
        }
        val total = perDay.fold(TirCounts.ZERO) { acc, d -> acc + d.counts }
        return TirPeriod(days, total, (total.total.toDouble() / minutes).coerceAtMost(1.0), perDay)
    }
}
