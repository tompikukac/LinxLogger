package com.example.linxlogger.stats

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** One line of the summary; [kind] colours the dot in the app. */
data class Finding(val kind: Kind, val text: String) {
    enum class Kind { ALERT, NOTE, GOOD, INFO }
}

/**
 * M22 (revised 2026-12-31, user): the summary's sentences, in Hungarian — only relationships the table can't show
 * ([SummaryInsights]), strongest first, at most [MAX]; a warning first when too few readings are there. Pure, unit-tested.
 */
object SummaryText {
    const val MAX = 5
    val HU: Locale = Locale.forLanguageTag("hu-HU")

    fun duration(min: Long): String = when {
        min < 60 -> "$min perc"
        min % 60 == 0L -> "${min / 60} óra"
        else -> "${min / 60} óra ${min % 60} perc"
    }

    fun findings(d: SummaryData): List<Finding> {
        val c = d.current
        if (c.readings == 0) return listOf(Finding(Finding.Kind.INFO, "Az elmúlt ${d.days} napból nincs mérés."))
        val out = mutableListOf<Finding>()
        if (!c.enough) out += Finding(
            Finding.Kind.INFO,
            "Az elmúlt ${d.days} nap méréseinek csak ${(c.coverage * 100).roundToInt()} %-a van meg — az összefüggések bizonytalanabbak.",
        )
        val top = d.insights.sortedByDescending { it.strength }.take(MAX)
        out += if (top.isEmpty()) listOf(
            Finding(
                Finding.Kind.INFO,
                "Ebben az időszakban nem találtam egyértelmű összefüggést. Több jegyzet segít: étkezés mennyiséggel (pl. „2 bejgli”), edzés, alkohol.",
            )
        ) else top.map { Finding(it.kind, it.text) }
        return out
    }
}

/**
 * M22: the text for "Elemzés Claude-dal" (pure, unit-tested), in Hungarian — a request that asks for relationships rather
 * than numbers, the relationships the app found, the numbers, and the notes with their text. Never the sensor serial or
 * address.
 */
object SummaryShare {
    const val MAX_EPISODES = 40
    const val MAX_MEALS = 60
    const val MAX_NOTE_CHARS = 200

    private fun n(v: Double) = SummaryInsights.n(v)

    /** Category names in Hungarian (the app's own labels are English). */
    fun categoryHu(c: com.example.linxlogger.notes.NoteCategory?): String = when (c) {
        com.example.linxlogger.notes.NoteCategory.BG_CHECK -> "ujjbegyes mérés"
        com.example.linxlogger.notes.NoteCategory.MEAL -> "étkezés"
        com.example.linxlogger.notes.NoteCategory.EXERCISE -> "edzés"
        com.example.linxlogger.notes.NoteCategory.ALCOHOL -> "alkohol"
        com.example.linxlogger.notes.NoteCategory.SENSOR -> "szenzor"
        com.example.linxlogger.notes.NoteCategory.OTHER -> "egyéb"
        null -> "–"
    }
    private fun pct(share: Double) = String.format(Locale.US, "%.1f %%", share * 100).replace('.', ',')
    private fun noteText(s: String) = s.trim().replace("\r", "").replace("\n", " / ").let {
        if (it.length > MAX_NOTE_CHARS) it.take(MAX_NOTE_CHARS) + "…" else it
    }

    fun text(d: SummaryData, zone: TimeZone): String {
        fun fmt(p: String) = SimpleDateFormat(p, SummaryText.HU).apply { timeZone = zone }
        val day = fmt("MMM d."); val year = fmt("yyyy. MMM d."); val at = fmt("MMM d. (EEE) HH:mm")
        val c = d.current; val p = d.previous
        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }

        line("A vércukor-összefoglalóm a LinxLogger CGM-appból: az elmúlt ${d.days} nap (${day.format(d.fromMs)} – ${year.format(d.toMs)}), összevetve az azt megelőző ${d.days} nappal.")
        line("Mértékegység: mmol/L, percenként egy szenzorérték. Nem használok inzulint. Nem minden étkezést rögzítek, tehát a jegyzet hiánya nem jelenti, hogy nem ettem.")
        line()
        line("Kérlek, elemezd:")
        line("- Csak az alábbi adatokból dolgozz, ne feltételezz olyat, ami nincs benne.")
        line("- Összefüggéseket keress, ne a számokat ismételd: mi előzi meg a mélypontokat és a kiugrásokat, mely ételek, napszakok, esti események hatnak, mi változott.")
        line("- Mondd meg, mire figyeljek, és mit érdemes megbeszélnem a kezelőorvosommal. Gyógyszer- vagy adagolási tanácsot ne adj.")
        line("- A legfontosabb elöl, röviden, magyarul.")
        line()
        if (d.insights.isNotEmpty()) {
            line("AMIT AZ APP TALÁLT")
            for (i in d.insights.sortedByDescending { it.strength }) line("- ${i.text}")
            line()
        }
        line("SZÁMOK (elmúlt ${d.days} nap | az előtte lévő ${d.days} nap)")
        fun row(label: String, a: String?, b: String?) = line("$label: ${a ?: "–"} | ${b ?: "–"}")
        row("Meglévő mérések", pct(c.coverage), pct(p.coverage))
        row("Átlag", c.meanMmol?.let(::n), p.meanMmol?.let(::n))
        row("Szórás (SD)", c.sdMmol?.let(::n), p.sdMmol?.let(::n))
        row("CV", c.cv?.let(::pct), p.cv?.let(::pct))
        row("GMI", c.gmiPercent?.let { "${n(it)} %" }, p.gmiPercent?.let { "${n(it)} %" })
        fun shares(label: String, f: (PeriodNumbers) -> Double) =
            row(label, c.takeIf { it.readings > 0 }?.let { pct(f(it)) }, p.takeIf { it.readings > 0 }?.let { pct(f(it)) })
        shares("3,9–10,0 között") { it.inRange }
        shares("3,9 alatt") { it.below }
        shares("3,0 alatt") { it.veryLow }
        shares("10,0 felett") { it.above }
        shares("13,9 felett") { it.veryHigh }
        for ((label, x) in listOf("Éjjel 0–6" to d.night, "Nappal 6–24" to d.day)) {
            if (x.readings > 0) line("$label (elmúlt ${d.days} nap): átlag ${n(x.meanMmol!!)}, 3,9–10,0 között ${pct(x.inRange)}, 3,9 alatt ${pct(x.below)}, 10,0 felett ${pct(x.above)}")
        }
        line()

        line("ÓRÁNKÉNT (medián, 3,9 alatt %, 10,0 felett %)")
        for (h in d.hourly.filterNotNull()) {
            line(String.format(Locale.US, "%02d: %s, %.0f %%, %.0f %%", h.hour, n(h.median), h.belowShare * 100, h.aboveShare * 100))
        }
        line()

        fun episodes(title: String, list: List<Episode>, extreme: (Episode) -> String) {
            line("$title: ${list.size}")
            for (e in list.take(MAX_EPISODES)) line("${at.format(e.startMs)}, ${SummaryText.duration(e.minutes)}, ${extreme(e)}")
            if (list.size > MAX_EPISODES) line("… és még ${list.size - MAX_EPISODES}")
            line()
        }
        episodes("MÉLYPONTOK (3,9 alatt legalább 15 percig)", d.lows) { "legalacsonyabb ${n(it.lowest)}" }
        episodes("NAGYON MAGAS SZAKASZOK (13,9 felett legalább 15 percig)", d.veryHighs) { "legmagasabb ${n(it.highest)}" }

        val shown = mutableSetOf<Long>()
        if (d.meals.isNotEmpty()) {
            line("ÉTKEZÉSEK (idő, jegyzet, felismert étel, kiindulás → csúcs 3 órán belül, csúcs ideje, 10,0 alatt újra, terhelés mmol/L·óra, megjegyzés)")
            for (m in d.meals.takeLast(MAX_MEALS)) {
                val x = m.metrics
                val food = if (m.parsed.items.isEmpty()) "–" else SummaryInsights.foodLabel(m.text)
                val values = if (x.peak == null) "nincs elég mérés" else {
                    val back = when (x.backMin) { null -> "5 órán belül nem"; 0 -> "nem ment 10 fölé"; else -> SummaryText.duration(x.backMin.toLong()) }
                    "${n(x.start!!)} → ${n(x.peak)}, ${SummaryText.duration(x.peakAfterMin!!.toLong())}, $back, ${n(x.load!!)}"
                }
                val flag = when (x.status) {
                    MealMetrics.Status.SECOND_RISE -> ", második emelkedés (valószínűleg nem rögzített nassolás)"
                    MealMetrics.Status.ANOTHER_MEAL -> ", 3 órán belül újabb étkezés"
                    else -> ""
                }
                line("${at.format(m.epochMillis)}, \"${noteText(m.text)}\", $food, $values$flag")
                shown += m.epochMillis
            }
            if (d.meals.size > MAX_MEALS) line("(csak az utolsó $MAX_MEALS étkezés)")
            line()
        }
        for ((title, list, hours) in listOf(Triple("EDZÉS", d.exercise, 6), Triple("ALKOHOL", d.alcohol, 12))) {
            if (list.isEmpty()) continue
            line("$title (idő, jegyzet, kiindulás, legalacsonyabb $hours órán belül, mikor)")
            for (a in list) {
                line("${at.format(a.note.epochMillis)}, \"${noteText(a.note.text)}\", ${n(a.start)}, ${n(a.lowest)}, ${SummaryText.duration(a.lowestAfterMin)}")
                shown += a.note.epochMillis
            }
            line()
        }
        if (d.bgChecks.isNotEmpty()) {
            line("UJJBEGYES MÉRÉSEK (idő, mérő, szenzor)")
            for (b in d.bgChecks) { line("${at.format(b.note.epochMillis)}, ${n(b.meter)}, ${n(b.sensor)}"); if (b.note.text.isBlank()) shown += b.note.epochMillis }
            line()
        }
        val others = d.notes.filter { it.note.epochMillis !in shown && it.note.text.isNotBlank() }
        if (others.isNotEmpty()) {
            line("TOVÁBBI JEGYZETEK (idő, kategória, jegyzet, vércukor akkor)")
            for (x in others) {
                line("${at.format(x.note.epochMillis)}, ${categoryHu(x.note.category)}, \"${noteText(x.note.text)}\", ${x.glucose?.let(::n) ?: "–"}")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }
}
