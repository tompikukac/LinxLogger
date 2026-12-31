package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.notes.NoteCategory
import com.example.linxlogger.stats.Finding
import com.example.linxlogger.stats.Summary
import com.example.linxlogger.stats.Summary.DAY_MS
import com.example.linxlogger.stats.Summary.HOUR_MS
import com.example.linxlogger.stats.Summary.MINUTE_MS
import com.example.linxlogger.stats.SummaryData
import com.example.linxlogger.stats.SummaryNote
import com.example.linxlogger.stats.SummaryShare
import com.example.linxlogger.stats.SummaryText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.TimeZone

/** M22: the summary's numbers and its relationships (Hungarian), from made-up minute readings in UTC. */
class SummaryTest {
    private val zone = ZoneId.of("UTC")
    private val tz = TimeZone.getTimeZone("UTC")
    /** Wed 2026-12-30 00:00 UTC. */
    private val now = 1_798_588_800_000L
    private val mac = "AA:BB:CC:DD:EE:FF"

    private fun p(t: Long, mmol: Double) = RawPoint(t, mmol * MGDL_PER_MMOL, 0, mac)

    /** Every minute over 2 × [days] days back from now; value from [f] (time → mmol/L). */
    private fun series(days: Int, f: (Long) -> Double) =
        (0 until days * 2 * 1440).map { i -> val t = now - days * 2 * DAY_MS + i * MINUTE_MS; p(t, f(t)) }

    private fun hourOf(t: Long) = ((t / HOUR_MS) % 24).toInt()
    private fun minuteOfDay(t: Long) = ((t / MINUTE_MS) % 1440).toInt()
    /** Midnight of the day [back] days before now. */
    private fun day(back: Int) = now - back * DAY_MS

    /** A triangle meal response: +[rise] over 60 min, back down over 60 min, starting at [t]. */
    private fun meal(t: Long, rise: Double): (Long) -> Double = { x ->
        val m = (x - t) / MINUTE_MS
        when { m < 0 || m > 120 -> 0.0; m <= 60 -> rise * m / 60; else -> rise * (120 - m) / 60 }
    }

    private fun texts(d: SummaryData) = SummaryText.findings(d).map { it.text }

    // ── numbers ──────────────────────────────────────────────────────────
    @Test fun numbersCoverageMeanAndBands() {
        val pts = (0 until 100).map { now - DAY_MS + it * MINUTE_MS to if (it < 10) 3.5 else 6.0 }
        val n = Summary.numbers(pts, now - DAY_MS, now, withGmi = true)
        assertEquals(100.0 / 1440, n.coverage, 1e-9)
        assertEquals(5.75, n.meanMmol!!, 1e-9)
        assertEquals(0.10, n.below, 1e-9)
        assertNull(n.gmiPercent)
        assertFalse(n.enough)
    }

    @Test fun aLowCountsFromFifteenMinutes() {
        fun run(lowMin: Int) = (0 until 60).map { now + it * MINUTE_MS to if (it in 10 until 10 + lowMin) 3.4 else 6.0 }
        assertEquals(0, Summary.episodes(run(14)) { it < 3.9 }.size)
        assertEquals(15L, Summary.episodes(run(15)) { it < 3.9 }.single().minutes)
    }

    @Test fun aShortRiseDoesNotSplitALowButAGapDoes() {
        val dip = (0 until 45).map { now + it * MINUTE_MS to if (it in 20 until 25) 4.2 else 3.2 }
        assertEquals(1, Summary.episodes(dip) { it < 3.9 }.size)
        val gap = (0 until 20).map { now + it * MINUTE_MS to 3.2 } + (50 until 70).map { now + it * MINUTE_MS to 3.2 }
        assertEquals(2, Summary.episodes(gap) { it < 3.9 }.size)
    }

    @Test fun bgCheckComparesMeterWithTheSensor() {
        val pts = listOf(now - 2 * MINUTE_MS to 6.4, now + 30 * MINUTE_MS to 9.0)
        val b = Summary.bgCheck(SummaryNote(now, "", NoteCategory.BG_CHECK, 7.0 * MGDL_PER_MMOL), 7.0, pts)!!
        assertEquals(0.6, b.diff, 1e-9)
    }

    // ── findings: warnings and nothing found ─────────────────────────────
    @Test fun noReadingsFewReadingsAndNothingFound() {
        assertEquals(listOf("Az elmúlt 7 napból nincs mérés."), texts(Summary.compute(emptyList(), emptyList(), now, zone, 7)))
        val half = series(7) { 6.0 }.filterIndexed { i, _ -> i % 2 == 0 }
        val f = texts(Summary.compute(half, emptyList(), now, zone, 7))
        assertTrue(f[0], f[0].startsWith("Az elmúlt 7 nap méréseinek csak 50 %-a van meg"))
        assertTrue(f[1], f[1].startsWith("Ebben az időszakban nem találtam egyértelmű összefüggést."))
        // Steady data: nothing to say, and nothing repeated from the table.
        assertEquals(1, texts(Summary.compute(series(14) { 6.0 }, emptyList(), now, zone, 14)).size)
    }

    // ── relationships ────────────────────────────────────────────────────
    @Test fun lowsAfterExercise() {
        // Exercise at 17:00 on four days, a 30-min low at 20:00 the same days.
        val days = listOf(2, 5, 8, 11)
        val notes = days.map { SummaryNote(day(it) + 17 * HOUR_MS, "futás", NoteCategory.EXERCISE, null) }
        val pts = series(14) { t -> if (days.any { t in day(it) + 20 * HOUR_MS until day(it) + 20 * HOUR_MS + 30 * MINUTE_MS }) 3.3 else 6.0 }
        val f = SummaryText.findings(Summary.compute(pts, notes, now, zone, 14))
        assertEquals(Finding(Finding.Kind.ALERT, "A 4 mélypontból 4 edzés után (6 órán belül) jött."), f[0])
    }

    @Test fun reboundAfterLows() {
        // Three lows at 04:00, each followed by 11.0 an hour later.
        val days = listOf(3, 6, 9)
        val pts = series(14) { t ->
            val d = days.firstOrNull { t in day(it) + 4 * HOUR_MS until day(it) + 6 * HOUR_MS }
            when { d == null -> 6.0; t < day(d) + 4 * HOUR_MS + 20 * MINUTE_MS -> 3.3; t < day(d) + 5 * HOUR_MS -> 6.0; else -> 11.0 }
        }
        assertTrue(texts(Summary.compute(pts, emptyList(), now, zone, 14)).any {
            it == "3 mélypont után 2 órán belül 10 fölé ment — ez gyakran a mélypont túlkezelésének a jele."
        })
    }

    @Test fun alcoholEveningsAndTheFollowingNight() {
        // Alcohol at 21:00 on three days; the night after at 8.0, other nights 6.0.
        val days = listOf(3, 7, 10)
        val notes = days.map { SummaryNote(day(it) + 21 * HOUR_MS, "2 pohár bor", NoteCategory.ALCOHOL, null) }
        val pts = series(14) { t -> if (days.any { t in day(it - 1) until day(it - 1) + 6 * HOUR_MS }) 8.0 else 6.0 }
        assertTrue(texts(Summary.compute(pts, notes, now, zone, 14)).any {
            it == "A 3 rögzített esti alkohol utáni éjszakán az átlag 8,0 volt, a többi éjszakán 6,0."
        })
    }

    @Test fun dawnRise() {
        // Every day 6.0 until 03:00, then up to 7.5 by 06:30, then back to 6.0 by 08:00.
        val pts = series(14) { t ->
            val m = minuteOfDay(t)
            when { m < 180 -> 6.0; m <= 390 -> 6.0 + 1.5 * (m - 180) / 210; m <= 480 -> 7.5 - 1.5 * (m - 390) / 90; else -> 6.0 }
        }
        assertTrue(texts(Summary.compute(pts, emptyList(), now, zone, 14)).any {
            it.startsWith("Hajnali emelkedés: étkezés nélkül 3 óra és fél 7 között medián +1,")
        })
    }

    @Test fun foodsComparedAndTheAmountMatters() {
        val meals = listOf(
            Triple(2, "2 bejgli", 4.0), Triple(4, "2 bejgli", 4.2), Triple(6, "3 bejgli", 5.6), Triple(8, "3 bejgli", 5.4),
            Triple(3, "1 alma", 1.4), Triple(5, "1 alma", 1.6),
        ).map { (back, text, rise) -> Triple(day(back) + 12 * HOUR_MS, text, rise) }
        val notes = meals.map { (t, text, _) -> SummaryNote(t, text, NoteCategory.MEAL, null) }
        val pts = series(14) { t -> 6.0 + meals.sumOf { (mt, _, rise) -> meal(mt, rise)(t) } }
        val f = texts(Summary.compute(pts, notes, now, zone, 14))
        assertTrue(f.joinToString("\n"), f.any { it == "A mennyiség számít: 2 db bejgli után +4,1, 3 db bejgli után +5,5 (medián)." })
        assertTrue(f.joinToString("\n"), f.any { it.startsWith("A rögzített ételek közül 2 db bejgli után emelkedett a legtöbbet (+4,1, közepes), 1 db alma után a legkevésbé (+1,5).") })
    }

    @Test fun weekendAndSecondHalf() {
        // Weekends (Sat/Sun) at 11.0 the whole day; the first 7 days 9–11 in the evenings.
        val pts = series(14) { t ->
            val dow = java.time.Instant.ofEpochMilli(t).atZone(zone).dayOfWeek
            when {
                dow == java.time.DayOfWeek.SATURDAY || dow == java.time.DayOfWeek.SUNDAY -> 11.0
                t < now - 7 * DAY_MS && hourOf(t) >= 18 -> 10.5
                else -> 6.0
            }
        }
        val f = texts(Summary.compute(pts, emptyList(), now, zone, 14))
        assertTrue(f.joinToString("\n"), f.any { it == "Hétvégén az idő 0 %-a volt 3,9–10,0 között, hétköznap 88 %-a." })
        assertTrue(f.joinToString("\n"), f.any { it.startsWith("Az időszak második fele jobb volt") && it.contains("leginkább este") })
    }

    @Test fun unnotedRisesAreAHint() {
        // +3.0 every evening at 19:00, no notes.
        val pts = series(7) { t -> 6.0 + (0 until 14).sumOf { meal(day(it) + 19 * HOUR_MS, 3.0)(t) } }
        assertTrue(texts(Summary.compute(pts, emptyList(), now, zone, 7)).any {
            it.startsWith("7 gyors emelkedés (legalább +2,5 egy órán belül) jegyzet nélkül, többségük este (16–22).")
        })
    }

    // ── share text ───────────────────────────────────────────────────────
    @Test fun shareTextIsHungarianWithTheNotes() {
        val notes = listOf(
            SummaryNote(day(1), "Remegtem\nfutás után", NoteCategory.OTHER, null),
            SummaryNote(now - 20 * DAY_MS, "túl régi", NoteCategory.OTHER, null),
        )
        val text = SummaryShare.text(Summary.compute(series(7) { 6.0 }, notes, now, zone, 7), tz)
        assertTrue(text, text.startsWith("A vércukor-összefoglalóm a LinxLogger CGM-appból: az elmúlt 7 nap"))
        assertTrue(text.contains("Nem használok inzulint."))
        assertTrue(text.contains("Gyógyszer- vagy adagolási tanácsot ne adj."))
        assertTrue(text, text.contains("3,9–10,0 között: 100,0 % | 100,0 %"))
        assertTrue(text, text.contains(", egyéb, \"Remegtem / futás után\", 6,0"))
        assertFalse(text.contains("túl régi"))
        assertFalse(text.contains(mac))
    }
}
