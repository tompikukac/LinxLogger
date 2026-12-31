package com.example.linxlogger.stats

import com.example.linxlogger.notes.FoodParser
import com.example.linxlogger.notes.NoteCategory
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A relationship found in the data; [strength] ranks them (higher = shown first). */
data class Insight(val kind: Finding.Kind, val strength: Double, val text: String)

/**
 * M22 revised (2026-12-31, user): relationships the table can't show, in Hungarian — what came before the lows, rebounds,
 * evening events vs the night, foods compared, dawn rise, weekday vs weekend, first vs second half, unnoted rises.
 * Pure, unit-tested. **Not every meal is noted** (user): statements are only about noted events, compared with all
 * nights/days, and every rule needs a minimum of cases and a clear difference.
 */
object SummaryInsights {
    private const val M = 60_000L
    private const val H = 60 * M
    private const val D = 24 * H

    /** Hungarian decimal: "6,2". */
    fun n(v: Double) = String.format(Locale.US, "%.1f", v).replace('.', ',')
    fun signed(v: Double) = (if (v >= 0) "+" else "−") + n(abs(v))
    private fun pct(v: Double) = "${(v * 100).roundToInt()} %"
    private fun hh(h: Int) = String.format(Locale.US, "%02d:00", ((h % 24) + 24) % 24)

    /** Everything the rules need. [pts]: readings (time, mmol/L) of the period, oldest first, severe left out. */
    class Input(
        val pts: List<Pair<Long, Double>>,
        val notes: List<SummaryNote>,
        val meals: List<MealRow>,
        val lows: List<Episode>,
        val fromMs: Long,
        val toMs: Long,
        val zone: ZoneId,
    ) {
        fun date(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        fun hour(t: Long): Int = Instant.ofEpochMilli(t).atZone(zone).hour
        fun at(d: LocalDate, hour: Int, minute: Int = 0): Long = d.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        fun between(from: Long, to: Long): List<Pair<Long, Double>> {
            var i = pts.binarySearch { it.first.compareTo(from) }.let { if (it < 0) -it - 1 else it }
            val out = ArrayList<Pair<Long, Double>>()
            while (i < pts.size && pts[i].first < to) { out += pts[i]; i++ }
            return out
        }
        fun notesOf(c: NoteCategory) = notes.filter { it.category == c }
    }

    fun all(inp: Input): List<Insight> =
        listOfNotNull(lowsBefore(inp), rebound(inp), dawn(inp), halves(inp), weekend(inp), unnotedRises(inp)) +
            nights(inp) + foods(inp)

    // ── 1. what came before the lows ─────────────────────────────────────
    fun lowsBefore(inp: Input): Insight? {
        val lows = inp.lows
        if (lows.size < 2) return null
        val period = (inp.toMs - inp.fromMs).toDouble()
        data class Cause(val label: String, val windows: List<LongRange>)
        val bigMeals = inp.meals.filter { (it.metrics.peak ?: 0.0) > Summary.HIGH_MMOL }
        val causes = listOf(
            Cause("edzés után (6 órán belül)", inp.notesOf(NoteCategory.EXERCISE).map { it.epochMillis..it.epochMillis + 6 * H }),
            Cause("alkohol után (12 órán belül)", inp.notesOf(NoteCategory.ALCOHOL).map { it.epochMillis..it.epochMillis + 12 * H }),
            Cause("egy 10 fölé menő étkezés utáni esésben (5 órán belül)", bigMeals.map { it.epochMillis + 30 * M..it.epochMillis + 5 * H }),
        )
        val best = causes.mapNotNull { c ->
            if (c.windows.isEmpty()) return@mapNotNull null
            val k = lows.count { l -> c.windows.any { l.startMs in it } }
            // How often a low would land in such a window by chance: the windows' share of the period.
            val covered = union(c.windows, inp.fromMs, inp.toMs) / period
            val expected = lows.size * covered
            if (k >= 2 && k * 2 >= lows.size && k >= 2 * expected) Triple(c, k, k.toDouble() / lows.size) else null
        }.maxByOrNull { it.third } ?: return null
        val (c, k, share) = best
        return Insight(Finding.Kind.ALERT, 2.0 + share, "A ${lows.size} mélypontból $k ${c.label} jött.")
    }

    /** Total length of [ranges] inside [from, to). */
    private fun union(ranges: List<LongRange>, from: Long, to: Long): Long {
        var total = 0L; var end = Long.MIN_VALUE
        for (r in ranges.map { maxOf(it.first, from)..minOf(it.last, to) }.filter { it.first < it.last }.sortedBy { it.first }) {
            if (r.first > end) { total += r.last - r.first; end = r.last }
            else if (r.last > end) { total += r.last - end; end = r.last }
        }
        return total
    }

    // ── 2. rebound after lows ────────────────────────────────────────────
    fun rebound(inp: Input): Insight? {
        if (inp.lows.size < 2) return null
        val k = inp.lows.count { l -> inp.between(l.endMs, l.endMs + 2 * H).any { it.second > Summary.HIGH_MMOL } }
        if (k < 2 || k * 10 < inp.lows.size * 3) return null
        return Insight(
            Finding.Kind.NOTE, 1.8,
            "$k mélypont után 2 órán belül 10 fölé ment — ez gyakran a mélypont túlkezelésének a jele.",
        )
    }

    // ── 3. evening events vs the night ───────────────────────────────────
    data class Night(val date: LocalDate, val mean: Double, val low: Boolean)

    fun nightsOf(inp: Input): List<Night> {
        val out = mutableListOf<Night>()
        var d = inp.date(inp.fromMs)
        val last = inp.date(inp.toMs)
        while (!d.isAfter(last)) {
            val from = inp.at(d, 0); val to = inp.at(d, 6)
            if (from >= inp.fromMs && to <= inp.toMs) {
                val v = inp.between(from, to)
                if (v.size >= 360 * 0.7) out += Night(d, v.map { it.second }.average(), inp.lows.any { it.startMs in from until to })
            }
            d = d.plusDays(1)
        }
        return out
    }

    fun nights(inp: Input): List<Insight> {
        val nights = nightsOf(inp)
        if (nights.size < 5) return emptyList()
        data class Event(val label: String, val notes: List<Long>, val fromHour: Int, val toHour: Int)
        val events = listOf(
            Event("esti edzés", inp.notesOf(NoteCategory.EXERCISE).map { it.epochMillis }, 15, 27),
            Event("esti alkohol", inp.notesOf(NoteCategory.ALCOHOL).map { it.epochMillis }, 17, 28),
            Event("késői (20 óra utáni) vacsora", inp.notesOf(NoteCategory.MEAL).map { it.epochMillis }, 20, 27),
        )
        return events.mapNotNull { e ->
            // The night of date D follows an event between D−1 fromHour and D (toHour − 24).
            val withEvent = nights.filter { night ->
                val from = inp.at(night.date.minusDays(1), 0) + e.fromHour * H
                val to = inp.at(night.date.minusDays(1), 0) + e.toHour * H
                e.notes.any { it in from until to }
            }
            val others = nights - withEvent.toSet()
            if (withEvent.size < 2 || others.size < 3) return@mapNotNull null
            val lowA = withEvent.count { it.low }.toDouble() / withEvent.size
            val lowB = others.count { it.low }.toDouble() / others.size
            val a = withEvent.map { it.mean }.average(); val b = others.map { it.mean }.average()
            when {
                lowA >= 0.5 && lowA >= lowB + 0.3 -> Insight(
                    Finding.Kind.ALERT, 1.5 + lowA - lowB,
                    "A ${withEvent.size} rögzített ${e.label} utáni éjszakából ${withEvent.count { it.low }}-ben volt mélypont, a többi éjszakának ${pct(lowB)}-ában.",
                )
                abs(a - b) >= 0.7 -> Insight(
                    if (a > b) Finding.Kind.NOTE else Finding.Kind.INFO, abs(a - b) / 2,
                    "A ${withEvent.size} rögzített ${e.label} utáni éjszakán az átlag ${n(a)} volt, a többi éjszakán ${n(b)}.",
                )
                else -> null
            }
        }
    }

    // ── 4. foods compared ────────────────────────────────────────────────
    fun foods(inp: Input): List<Insight> {
        val list = FoodStats.build(inp.meals)
        val out = mutableListOf<Insight>()
        // A food eaten in different amounts: does the amount show?
        list.foods.filter { it.amounts.size >= 2 }.maxByOrNull { it.amounts.last().rise - it.amounts.first().rise }?.let { f ->
            val lo = f.amounts.first(); val hi = f.amounts.last()
            if (hi.rise - lo.rise >= 1.0) out += Insight(
                Finding.Kind.INFO, (hi.rise - lo.rise) / 3,
                "A mennyiség számít: ${f.label(lo)} után ${signed(lo.rise)}, ${f.label(hi)} után ${signed(hi.rise)} (medián).",
            )
        }
        // Different foods: the one that raised most vs least.
        val single = list.foods.map { f -> f to f.amounts.maxBy { it.n } }
        if (single.size >= 2) {
            val (fHi, aHi) = single.maxBy { it.second.rise }
            val (fLo, aLo) = single.minBy { it.second.rise }
            if (aHi.rise - aLo.rise >= 1.5) out += Insight(
                Finding.Kind.INFO, (aHi.rise - aLo.rise) / 3,
                "A rögzített ételek közül ${fHi.label(aHi)} után emelkedett a legtöbbet (${signed(aHi.rise)}, ${aHi.shape.label}), " +
                    "${fLo.label(aLo)} után a legkevésbé (${signed(aLo.rise)}).",
            )
        }
        return out
    }

    // ── 5. dawn rise ─────────────────────────────────────────────────────
    fun dawn(inp: Input): Insight? {
        val meals = inp.notesOf(NoteCategory.MEAL).map { it.epochMillis }
        val rises = mutableListOf<Double>()
        var d = inp.date(inp.fromMs)
        while (!d.isAfter(inp.date(inp.toMs))) {
            val t3 = inp.at(d, 3); val t6 = inp.at(d, 6, 30)
            if (t3 - 15 * M >= inp.fromMs && t6 + 15 * M <= inp.toMs && meals.none { it in inp.at(d, 2) until inp.at(d, 7) }) {
                val a = inp.between(t3 - 15 * M, t3 + 15 * M); val b = inp.between(t6 - 15 * M, t6 + 15 * M)
                if (a.size >= 15 && b.size >= 15) rises += b.map { it.second }.average() - a.map { it.second }.average()
            }
            d = d.plusDays(1)
        }
        if (rises.size < 5) return null
        val median = rises.sorted()[rises.size / 2]
        val share = rises.count { it >= 0.5 }.toDouble() / rises.size
        if (median < 1.0 || share < 0.6) return null
        return Insight(
            Finding.Kind.NOTE, median / 2,
            "Hajnali emelkedés: étkezés nélkül 3 óra és fél 7 között medián ${signed(median)}, a napok ${pct(share)}-án legalább +0,5.",
        )
    }

    // ── 6. weekday vs weekend ────────────────────────────────────────────
    fun weekend(inp: Input): Insight? {
        val byDay = inp.pts.groupBy { inp.date(it.first) }
        fun weekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
        val full = byDay.filter { it.value.size >= 1440 * 0.7 }
        val we = full.filterKeys(::weekend).values.flatten()
        val wd = full.filterKeys { !weekend(it) }.values.flatten()
        if (full.keys.count(::weekend) < 2 || full.keys.count { !weekend(it) } < 3) return null
        fun tir(v: List<Pair<Long, Double>>) = v.count { TirBand.of(it.second) == TirBand.IN_RANGE }.toDouble() / v.size
        val a = tir(we); val b = tir(wd)
        if (abs(a - b) < 0.10) return null
        return Insight(
            if (a < b) Finding.Kind.NOTE else Finding.Kind.INFO, abs(a - b) * 3,
            "Hétvégén az idő ${pct(a)}-a volt 3,9–10,0 között, hétköznap ${pct(b)}-a.",
        )
    }

    // ── 7. first vs second half ──────────────────────────────────────────
    fun halves(inp: Input): Insight? {
        val mid = (inp.fromMs + inp.toMs) / 2
        val first = inp.pts.filter { it.first < mid }; val second = inp.pts.filter { it.first >= mid }
        val halfMin = (mid - inp.fromMs) / M
        if (first.size < halfMin * 0.7 || second.size < halfMin * 0.7) return null
        fun tir(v: List<Pair<Long, Double>>) = v.count { TirBand.of(it.second) == TirBand.IN_RANGE }.toDouble() / v.size
        val blocks = listOf("éjjel" to 0, "délelőtt" to 6, "délután" to 12, "este" to 18)
        val byBlock = blocks.mapNotNull { (label, h) ->
            val a = first.filter { inp.hour(it.first) in h until h + 6 }.map { it.second }
            val b = second.filter { inp.hour(it.first) in h until h + 6 }.map { it.second }
            if (a.size < 60 || b.size < 60) null else Triple(label, a.average(), b.average())
        }
        val block = byBlock.maxByOrNull { abs(it.third - it.second) }
        val t1 = tir(first); val t2 = tir(second)
        if (abs(t2 - t1) < 0.08 && (block == null || abs(block.third - block.second) < 0.8)) return null
        val better = t2 >= t1
        val where = block?.takeIf { abs(it.third - it.second) >= 0.5 }?.let { "; leginkább ${it.first} (átlag ${n(it.second)} → ${n(it.third)})" } ?: ""
        return Insight(
            if (better) Finding.Kind.GOOD else Finding.Kind.NOTE, abs(t2 - t1) * 4,
            "Az időszak második fele ${if (better) "jobb" else "rosszabb"} volt: 3,9–10,0 között ${pct(t1)} → ${pct(t2)}$where.",
        )
    }

    // ── 8. fast rises without a note ─────────────────────────────────────
    /** Starts of rises of ≥ 2.5 within an hour (one per 3 h), as (time of the low point, rise). */
    fun rises(pts: List<Pair<Long, Double>>): List<Long> {
        val out = mutableListOf<Long>()
        var j = 0
        var last = Long.MIN_VALUE
        for (i in pts.indices) {
            while (pts[j].first < pts[i].first - H) j++
            if (pts[i].first < last + 3 * H) continue
            var minK = j
            for (k in j..i) if (pts[k].second < pts[minK].second) minK = k
            if (pts[i].second - pts[minK].second >= 2.5) { out += pts[minK].first; last = pts[minK].first }
        }
        return out
    }

    fun unnotedRises(inp: Input): Insight? {
        val meals = inp.notesOf(NoteCategory.MEAL).map { it.epochMillis }
        val unnoted = rises(inp.pts).filter { t -> meals.none { it in t - 45 * M..t + 30 * M } }
        if (unnoted.size < 4) return null
        val blocks = listOf("reggel (6–10)" to 6..9, "napközben (10–16)" to 10..15, "este (16–22)" to 16..21, "éjjel (22–6)" to listOf(22, 23, 0, 1, 2, 3, 4, 5))
        val (label, k) = blocks.map { (l, hours) -> l to unnoted.count { inp.hour(it) in hours } }.maxBy { it.second }
        val where = if (k * 2 > unnoted.size) ", többségük $label" else ""
        return Insight(
            Finding.Kind.INFO, 0.1,
            "${unnoted.size} gyors emelkedés (legalább +2,5 egy órán belül) jegyzet nélkül$where. Ha ezek étkezések voltak, a rögzítésük az ételekről is többet mutatna.",
        )
    }

    /** For tests and the share text: "2 db bejgli". */
    fun foodLabel(text: String) = FoodParser.describe(FoodParser.parse(text))
}
