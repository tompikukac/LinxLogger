package com.example.linxlogger.stats

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/** One line of the summary; [kind] orders them and colours the dot in the app. */
data class Finding(val kind: Kind, val text: String) {
    enum class Kind { ALERT, NOTE, GOOD, INFO }
}

/**
 * M22: the rule-based summary (pure, unit-tested) — a few sentences built only from [SummaryData], so every number is
 * the app's own. Order: data coverage warning, time in range, then alerts, notes, good news, information.
 */
object SummaryText {
    private fun pct(share: Double): String =
        if (share > 0 && share < 0.1) String.format(Locale.US, "%.1f %%", share * 100) else "${(share * 100).roundToInt()} %"

    private fun mmol(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun signed(v: Double) = String.format(Locale.US, "%+.1f", v)

    fun duration(min: Long): String = when {
        min < 60 -> "$min min"
        min % 60 == 0L -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }

    private fun hh(h: Int) = String.format(Locale.US, "%02d:00", ((h % 24) + 24) % 24)

    /** The 3-hour window (by start hour) holding most of [hours]; (start, count). */
    fun busiestWindow(hours: List<Int>): Pair<Int, Int> =
        (0 until 24).map { s -> s to hours.count { (it - s + 24) % 24 < 3 } }.maxBy { it.second }

    fun findings(d: SummaryData, zone: TimeZone, locale: Locale): List<Finding> {
        val c = d.current
        val p = d.previous.takeIf { it.enough }
        val before = "the ${d.days} days before"
        val head = mutableListOf<Finding>()
        val rest = mutableListOf<Finding>()

        if (c.readings == 0) return listOf(Finding(Finding.Kind.INFO, "No readings in the last ${d.days} days."))
        if (!c.enough) head += Finding(
            Finding.Kind.INFO,
            "Only ${pct(c.coverage)} of the readings of the last ${d.days} days are there — the numbers may not be typical.",
        )

        // Time in range, always first.
        val tirChange = p?.let { val diff = ((c.inRange - it.inRange) * 100).roundToInt(); " (${if (diff >= 0) "+" else ""}$diff % vs $before)" } ?: ""
        head += Finding(
            if (c.inRange >= 0.7) Finding.Kind.GOOD else Finding.Kind.NOTE,
            "Time in range (3.9–10.0) ${pct(c.inRange)}$tirChange — goal over 70 %.",
        )

        // Lows.
        if (d.lows.isEmpty() && c.below < 0.01) {
            rest += Finding(Finding.Kind.GOOD, "No lows (below 3.9 for 15 min or more).")
        } else {
            val n = d.lows.size
            val s = StringBuilder()
            s.append(if (n == 0) "No lows of 15 min or more" else "$n low${if (n == 1) "" else "s"} (below 3.9 for 15 min or more)")
            s.append(", ${pct(c.below)} of the time below 3.9 — goal under 4 %")
            if (c.veryLow > 0) s.append("; ${pct(c.veryLow)} below 3.0 — goal under 1 %")
            s.append('.')
            if (n >= 2) {
                val hours = d.lows.map { java.util.Calendar.getInstance(zone).apply { timeInMillis = it.startMs }.get(java.util.Calendar.HOUR_OF_DAY) }
                val (start, k) = busiestWindow(hours)
                if (k >= 2 && k * 2 >= n) s.append(" ${if (k == n) "All" else "$k of them"} started between ${hh(start)} and ${hh(start + 3)}.")
            }
            rest += Finding(if (c.below >= 0.04 || c.veryLow >= 0.01) Finding.Kind.ALERT else Finding.Kind.NOTE, s.toString())
        }

        // Highs.
        val highHours = d.hourly.filterNotNull()
        val peakWindow = (0 until 24).mapNotNull { s ->
            val w = (0 until 3).mapNotNull { o -> highHours.firstOrNull { it.hour == (s + o) % 24 } }
            if (w.size < 3) null else s to w.map { it.median }.average()
        }.maxByOrNull { it.second }
        val highText = StringBuilder("${pct(c.above)} of the time above 10.0 — goal under 25 %")
        if (c.veryHigh > 0) highText.append("; ${pct(c.veryHigh)} above 13.9 — goal under 5 %")
        highText.append('.')
        if (peakWindow != null && peakWindow.second > Summary.HIGH_MMOL) {
            highText.append(" Highest between ${hh(peakWindow.first)} and ${hh(peakWindow.first + 3)} (median ${mmol(peakWindow.second)}).")
        }
        rest += Finding(if (c.above > 0.25 || c.veryHigh > 0.05) Finding.Kind.NOTE else Finding.Kind.GOOD, highText.toString())

        // Variability.
        c.cv?.let { cv ->
            val v = (cv * 100).roundToInt()
            rest += if (cv <= 0.36) Finding(Finding.Kind.GOOD, "Glucose is steady: CV $v % (goal 36 % or less).")
            else Finding(Finding.Kind.NOTE, "Large swings: CV $v % (goal 36 % or less).")
        }

        // Average / GMI.
        c.meanMmol?.let { mean ->
            val gmi = c.gmiPercent?.let { " (GMI ${String.format(Locale.US, "%.1f", it)} %)" } ?: ""
            val change = p?.meanMmol?.let { pm ->
                val diff = mean - pm
                if (abs(diff) >= 0.3) ", ${mmol(abs(diff))} ${if (diff > 0) "higher" else "lower"} than $before" else ", about the same as $before"
            } ?: ""
            rest += Finding(Finding.Kind.INFO, "Average ${mmol(mean)} mmol/L$gmi$change.")
        }

        // Night vs day.
        if (d.night.readings > 0 && d.day.readings > 0) {
            when {
                d.night.below >= d.day.below + 0.03 -> rest += Finding(
                    Finding.Kind.NOTE,
                    "More lows at night: ${pct(d.night.below)} below 3.9 between 00:00 and 06:00, ${pct(d.day.below)} during the day.",
                )
                d.night.inRange <= d.day.inRange - 0.15 -> rest += Finding(
                    Finding.Kind.NOTE,
                    "Nights are harder: ${pct(d.night.inRange)} in range between 00:00 and 06:00, ${pct(d.day.inRange)} during the day.",
                )
                d.day.inRange <= d.night.inRange - 0.15 -> rest += Finding(
                    Finding.Kind.INFO,
                    "Days are harder than nights: ${pct(d.day.inRange)} in range during the day, ${pct(d.night.inRange)} at night.",
                )
            }
        }

        // Meals.
        if (d.meals.isNotEmpty()) {
            val groups = d.meals.groupBy { it.time }
            val (time, ms) = groups.maxBy { (_, v) -> v.map { it.peak }.average() }
            val peak = ms.map { it.peak }.average()
            val rise = ms.map { it.rise }.average()
            val after = ms.map { it.peakAfterMin }.average().roundToInt().toLong()
            val backs = ms.mapNotNull { it.backMin }.filter { it > 0 }
            val back = if (backs.isEmpty()) "" else ", back in range after ${duration(backs.average().roundToInt().toLong())}"
            val label = if (groups.size > 1) "After ${time.label.lowercase()}" else "After meals"
            rest += Finding(
                if (peak > Summary.HIGH_MMOL) Finding.Kind.NOTE else Finding.Kind.GOOD,
                "$label the peak averaged ${mmol(peak)} (${signed(rise)}) after ${duration(after)}$back — ${ms.size} meal${if (ms.size == 1) "" else "s"}.",
            )
            if (d.meals.size >= 3) {
                val top = d.meals.maxBy { it.rise }
                if (top.peak > Summary.HIGH_MMOL) {
                    val day = SimpleDateFormat("EEE d MMM", locale).apply { timeZone = zone }.format(top.note.epochMillis)
                    val what = top.note.text.trim().lineSequence().firstOrNull()?.take(40)?.takeIf { it.isNotEmpty() }?.let { "“$it”" } ?: "a meal"
                    rest += Finding(Finding.Kind.INFO, "Biggest rise: $what on $day, ${mmol(top.start)} → ${mmol(top.peak)}.")
                }
            }
        }

        // Exercise and alcohol.
        if (d.exercise.isNotEmpty()) {
            val drop = d.exercise.map { it.start - it.lowest }.average()
            val lows = d.exercise.count { it.wentLow }
            rest += Finding(
                if (lows > 0) Finding.Kind.ALERT else Finding.Kind.INFO,
                "After exercise (${d.exercise.size}×) glucose fell by ${mmol(drop)} on average within 6 h" +
                    (if (lows > 0) "; $lows time${if (lows == 1) "" else "s"} below 3.9." else ", no lows."),
            )
        }
        if (d.alcohol.isNotEmpty()) {
            val lows = d.alcohol.count { it.wentLow }
            rest += Finding(
                if (lows > 0) Finding.Kind.ALERT else Finding.Kind.INFO,
                "After alcohol (${d.alcohol.size}×) the lowest within 12 h averaged ${mmol(d.alcohol.map { it.lowest }.average())}" +
                    (if (lows > 0) "; $lows time${if (lows == 1) "" else "s"} below 3.9." else ", no lows."),
            )
        }

        // Meter vs sensor.
        if (d.bgChecks.size >= 2) {
            val diff = d.bgChecks.map { it.diff }.average()
            val text = if (abs(diff) < 0.3) "Meter and sensor agree: ${mmol(abs(diff))} apart on average (${d.bgChecks.size} BG checks)."
            else "The sensor read ${mmol(abs(diff))} ${if (diff > 0) "lower" else "higher"} than the meter on average (${d.bgChecks.size} BG checks)."
            rest += Finding(if (abs(diff) >= 1.0) Finding.Kind.NOTE else Finding.Kind.INFO, text)
        }

        if (d.meals.isEmpty()) rest += Finding(
            Finding.Kind.INFO,
            "Tip: notes with the Meal category let the summary show how meals affect your glucose.",
        )
        return head + rest.sortedBy { it.kind.ordinal }
    }
}

/**
 * M22: the text for "Analyse with Claude" (pure, unit-tested) — a fixed request plus the numbers of [SummaryData] and the
 * notes with their text, compact enough to paste into a chat. Never the sensor serial or address.
 */
object SummaryShare {
    /** Above this many, meals are summarised per time of day plus the biggest rises. */
    const val MAX_MEALS = 40
    const val MAX_EPISODES = 40
    const val MAX_NOTE_CHARS = 200

    private fun mmol(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun pct(share: Double) = String.format(Locale.US, "%.1f %%", share * 100)
    private fun noteText(s: String) = s.trim().replace("\r", "").replace("\n", " / ").let {
        if (it.length > MAX_NOTE_CHARS) it.take(MAX_NOTE_CHARS) + "…" else it
    }

    fun text(d: SummaryData, zone: TimeZone, locale: Locale): String {
        fun fmt(p: String) = SimpleDateFormat(p, locale).apply { timeZone = zone }
        val day = fmt("d MMM"); val year = fmt("d MMM yyyy"); val at = fmt("EEE d MMM HH:mm")
        val c = d.current; val p = d.previous
        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }

        line("My glucose summary from LinxLogger (a CGM app): the last ${d.days} days (${day.format(d.fromMs)} – ${year.format(d.toMs)}), compared with the ${d.days} days before.")
        line("Units: mmol/L. One sensor reading per minute.")
        line()
        line("Please analyse it:")
        line("- Use only the data below; don't assume anything that isn't there.")
        line("- Look for patterns: time of day, nights, meals, exercise, alcohol, and what changed compared with the period before.")
        line("- Tell me what to watch and what might be worth discussing with my diabetes team. No medication or insulin dosing advice.")
        line("- Most important first, and keep it short.")
        line()
        line("NUMBERS (last ${d.days} days | the ${d.days} days before)")
        fun row(label: String, a: String?, b: String?) = line("$label: ${a ?: "–"} | ${b ?: "–"}")
        row("Data coverage", pct(c.coverage), pct(p.coverage))
        row("Average", c.meanMmol?.let(::mmol), p.meanMmol?.let(::mmol))
        row("SD", c.sdMmol?.let(::mmol), p.sdMmol?.let(::mmol))
        row("CV", c.cv?.let { pct(it) }, p.cv?.let { pct(it) })
        row("GMI", c.gmiPercent?.let { String.format(Locale.US, "%.1f %%", it) }, p.gmiPercent?.let { String.format(Locale.US, "%.1f %%", it) })
        fun shares(label: String, f: (PeriodNumbers) -> Double) =
            row(label, c.takeIf { it.readings > 0 }?.let { pct(f(it)) }, p.takeIf { it.readings > 0 }?.let { pct(f(it)) })
        shares("In range 3.9–10.0") { it.inRange }
        shares("Below 3.9") { it.below }
        shares("Below 3.0") { it.veryLow }
        shares("Above 10.0") { it.above }
        shares("Above 13.9") { it.veryHigh }
        for ((label, n) in listOf("Night 00–06" to d.night, "Day 06–24" to d.day)) {
            if (n.readings > 0) line("$label (last ${d.days} days): average ${mmol(n.meanMmol!!)}, in range ${pct(n.inRange)}, below 3.9 ${pct(n.below)}, above 10.0 ${pct(n.above)}")
        }
        line()

        line("BY HOUR OF DAY (median, % below 3.9, % above 10.0)")
        for (h in d.hourly.filterNotNull()) {
            line(String.format(Locale.US, "%02d: %s, %.0f %%, %.0f %%", h.hour, mmol(h.median), h.belowShare * 100, h.aboveShare * 100))
        }
        line()

        fun episodes(title: String, list: List<Episode>, extreme: (Episode) -> String) {
            line("$title: ${list.size}")
            for (e in list.take(MAX_EPISODES)) line("${at.format(e.startMs)}, ${SummaryText.duration(e.minutes)}, ${extreme(e)}")
            if (list.size > MAX_EPISODES) line("… and ${list.size - MAX_EPISODES} more")
            line()
        }
        episodes("LOWS (below 3.9 for 15 min or more)", d.lows) { "lowest ${mmol(it.lowest)}" }
        episodes("VERY HIGHS (above 13.9 for 15 min or more)", d.veryHighs) { "highest ${mmol(it.highest)}" }

        val shown = mutableSetOf<SummaryNote>()
        if (d.meals.isNotEmpty()) {
            line("MEALS (time, note, start → peak within 3 h, peak after, back at 10.0 or below after)")
            fun meal(m: MealResult) {
                val back = when (m.backMin) { null -> "not within 5 h"; 0L -> "never above 10.0"; else -> SummaryText.duration(m.backMin) }
                line("${at.format(m.note.epochMillis)}, \"${noteText(m.note.text)}\", ${mmol(m.start)} → ${mmol(m.peak)}, ${SummaryText.duration(m.peakAfterMin)}, $back")
                shown += m.note
            }
            if (d.meals.size <= MAX_MEALS) d.meals.forEach(::meal) else {
                for ((time, ms) in d.meals.groupBy { it.time }) {
                    line("${time.label}: ${ms.size} meals, average ${mmol(ms.map { it.start }.average())} → ${mmol(ms.map { it.peak }.average())}")
                }
                line("Biggest rises:")
                d.meals.sortedByDescending { it.rise }.take(15).sortedBy { it.note.epochMillis }.forEach(::meal)
                // The rest are covered by the averages above.
                shown += d.meals.map { it.note }
            }
            line()
        }
        for ((title, list, hours) in listOf(Triple("EXERCISE", d.exercise, 6), Triple("ALCOHOL", d.alcohol, 12))) {
            if (list.isEmpty()) continue
            line("$title (time, note, start, lowest within $hours h, after)")
            for (a in list) {
                line("${at.format(a.note.epochMillis)}, \"${noteText(a.note.text)}\", ${mmol(a.start)}, ${mmol(a.lowest)}, ${SummaryText.duration(a.lowestAfterMin)}")
                shown += a.note
            }
            line()
        }
        if (d.bgChecks.isNotEmpty()) {
            line("BG CHECKS (time, meter, sensor)")
            for (b in d.bgChecks) { line("${at.format(b.note.epochMillis)}, ${mmol(b.meter)}, ${mmol(b.sensor)}"); if (b.note.text.isBlank()) shown += b.note }
            line()
        }
        val others = d.notes.filter { it.note !in shown && it.note.text.isNotBlank() }
        if (others.isNotEmpty()) {
            line("OTHER NOTES (time, category, note, glucose then)")
            for (n in others) {
                val cat = n.note.category?.label ?: "–"
                line("${at.format(n.note.epochMillis)}, $cat, \"${noteText(n.note.text)}\", ${n.glucose?.let(::mmol) ?: "–"}")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }
}
