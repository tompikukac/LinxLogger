package com.example.linxlogger.stats

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** The five consensus bands (2019), classified on the displayed value (1 decimal). */
enum class TirBand(val label: String, val range: String) {
    VERY_HIGH("Very high", "> 13.9"),
    HIGH("High", "10.1–13.9"),
    IN_RANGE("In range", "3.9–10.0"),
    LOW("Low", "3.0–3.8"),
    VERY_LOW("Very low", "< 3.0");

    companion object {
        fun of(mmol: Double): TirBand {
            val shown = (mmol * 10).roundToLong() / 10.0
            return when {
                shown < 3.0 -> VERY_LOW
                shown < 3.9 -> LOW
                shown <= 10.0 -> IN_RANGE
                shown <= 13.9 -> HIGH
                else -> VERY_HIGH
            }
        }
    }
}

/** Percentile curves for one 15-min time-of-day slot (mmol/L); null where the slot has too few readings. */
data class AgpSlot(val p5: Double, val p25: Double, val p50: Double, val p75: Double, val p95: Double)

data class AgpResult(
    val days: Int,
    /** 96 slots (00:00, 00:15 …), smoothed; null = not enough readings in that slot. */
    val slots: List<AgpSlot?>,
    /** Share of all readings per band (sums to 1). */
    val bands: Map<TirBand, Double>,
    /** Local days in the window with ≥ 70 % of their readings. */
    val coveredDays: Int,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val meanMmol: Double?,
    val cv: Double?,
    /** Null until [coveredDays] ≥ 14 (the GMI tab's rule). */
    val gmi: Double?,
) {
    /** Consensus minimum: 14 days with ≥ 70 % of readings. */
    val reliable: Boolean get() = coveredDays >= Agp.MIN_DAYS
}

/**
 * Ambulatory Glucose Profile (pure, unit-tested): every day's readings laid over one 24-h
 * timeline in 15-min slots (local time of day), 5/25/50/75/95th percentiles, smoothed over ±30 min;
 * plus the five consensus time-in-range bands. Severe readings are left out.
 */
object Agp {
    const val SLOTS = 96
    const val SLOT_MIN = 15
    const val MIN_DAYS = 14
    /** A slot needs at least this many readings for percentiles. */
    const val MIN_PER_SLOT = 5
    /** Circular moving average over ±2 slots (±30 min), as AGP reports smooth their curves. */
    const val SMOOTH = 2
    val PERIOD_DAYS = listOf(14, 30, 90)
    private const val DAY_MS = 24 * 3_600_000L

    /** Linear-interpolated percentile of sorted values, p in 0…1. */
    fun percentile(sorted: List<Double>, p: Double): Double {
        val i = (sorted.size - 1) * p
        val lo = i.toInt(); val hi = minOf(lo + 1, sorted.lastIndex)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (i - lo)
    }

    fun slotOf(epochMillis: Long, zone: ZoneId): Int {
        val t = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalTime()
        return (t.hour * 60 + t.minute) / SLOT_MIN
    }

    private fun smooth(values: List<Double?>): List<Double?> = values.indices.map { i ->
        if (values[i] == null) return@map null
        val window = (-SMOOTH..SMOOTH).mapNotNull { values[Math.floorMod(i + it, values.size)] }
        window.average()
    }

    fun compute(points: List<RawPoint>, nowMs: Long, zone: ZoneId, days: Int): AgpResult {
        val from = nowMs - days * DAY_MS
        val usable = points.filter { it.epochMillis in from..nowMs && !it.isSevere }
        val mmol = usable.map { it.mgdl / MGDL_PER_MMOL }

        val perSlot = List(SLOTS) { mutableListOf<Double>() }
        usable.forEachIndexed { i, p -> perSlot[slotOf(p.epochMillis, zone)] += mmol[i] }
        val raw = perSlot.map { v -> if (v.size < MIN_PER_SLOT) null else v.sorted() }
        fun curve(p: Double) = smooth(raw.map { it?.let { s -> percentile(s, p) } })
        val c5 = curve(0.05); val c25 = curve(0.25); val c50 = curve(0.50); val c75 = curve(0.75); val c95 = curve(0.95)
        val slots = (0 until SLOTS).map { i ->
            val a = c5[i]; val b = c25[i]; val c = c50[i]; val d = c75[i]; val e = c95[i]
            if (a == null || b == null || c == null || d == null || e == null) null else AgpSlot(a, b, c, d, e)
        }

        val counts = mmol.groupingBy { TirBand.of(it) }.eachCount()
        val bands = TirBand.entries.associateWith { if (mmol.isEmpty()) 0.0 else (counts[it] ?: 0).toDouble() / mmol.size }

        val byDay = usable.groupingBy { Instant.ofEpochMilli(it.epochMillis).atZone(zone).toLocalDate() }.eachCount()
        // Full days = completed local days (today doesn't count yet), as on the GMI/Variability pages.
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val covered = byDay.count { (d, n) ->
            if (!d.isBefore(today)) return@count false
            val minutes = (d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - d.atStartOfDay(zone).toInstant().toEpochMilli()) / 60_000
            n >= Averages.MIN_COVERAGE * minutes
        }
        val mean = if (mmol.isEmpty()) null else mmol.average()
        val sd = mean?.let { m -> sqrt(mmol.sumOf { (it - m) * (it - m) } / mmol.size) }
        return AgpResult(
            days = days,
            slots = slots,
            bands = bands,
            coveredDays = covered,
            firstDate = byDay.keys.minOrNull(),
            lastDate = byDay.keys.maxOrNull(),
            meanMmol = mean,
            cv = if (mean != null && sd != null) sd / mean * 100 else null,
            // Like the GMI tab: only with ≥ 14 full days — fewer days would look like a lab value it isn't.
            gmi = if (covered >= Variability.GMI_MIN_DAYS) mean?.let { Variability.gmiPercent(it * MGDL_PER_MMOL) } else null,
        )
    }
    /** Lowest / highest top of the AGP chart's y axis (mmol/L). */
    const val CHART_TOP_MIN = 12.0
    const val CHART_TOP_MAX = 22.0

    /**
     * Top of the AGP chart: the highest 95th percentile plus a little headroom, rounded up to an even
     * number, never below 12 (the 10.0 line and the target band always stay well inside) and never
     * above 22. Empty profile ⇒ 12.
     */
    fun chartTop(slots: List<AgpSlot?>): Double {
        val max = slots.filterNotNull().maxOfOrNull { it.p95 } ?: return CHART_TOP_MIN
        val top = kotlin.math.ceil((max + 0.5) / 2.0) * 2.0
        return top.coerceIn(CHART_TOP_MIN, CHART_TOP_MAX)
    }
}
