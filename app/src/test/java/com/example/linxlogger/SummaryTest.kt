package com.example.linxlogger

import com.example.linxlogger.ble.MGDL_PER_MMOL
import com.example.linxlogger.data.RawPoint
import com.example.linxlogger.notes.NoteCategory
import com.example.linxlogger.stats.Finding
import com.example.linxlogger.stats.MealTime
import com.example.linxlogger.stats.Summary
import com.example.linxlogger.stats.Summary.DAY_MS
import com.example.linxlogger.stats.Summary.HOUR_MS
import com.example.linxlogger.stats.Summary.MINUTE_MS
import com.example.linxlogger.stats.SummaryNote
import com.example.linxlogger.stats.SummaryShare
import com.example.linxlogger.stats.SummaryText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

/** M22: the summary's numbers and its texts, from made-up minute readings (UTC, so hours are easy to read). */
class SummaryTest {
    private val zone = ZoneId.of("UTC")
    private val tz = TimeZone.getTimeZone("UTC")
    private val en = Locale.UK
    /** 2026-12-30 00:00 UTC, a whole day, so hours of day are plain. */
    private val now = 1_798_588_800_000L
    private val mac = "AA:BB:CC:DD:EE:FF"

    private fun p(t: Long, mmol: Double) = RawPoint(t, mmol * MGDL_PER_MMOL, 0, mac)
    private fun pairs(vararg v: Pair<Long, Double>) = v.toList()

    /** Every minute over [days] × 2 days back from now, value from [f] (time → mmol/L). */
    private fun series(days: Int, f: (Long) -> Double) =
        (0 until days * 2 * 1440).map { i -> val t = now - days * 2 * DAY_MS + i * MINUTE_MS; p(t, f(t)) }

    private fun hourOfDay(t: Long) = ((t / HOUR_MS) % 24).toInt()

    // ── numbers ──────────────────────────────────────────────────────────
    @Test fun numbersCoverageMeanAndBands() {
        val pts = (0 until 100).map { now - DAY_MS + it * MINUTE_MS to if (it < 10) 3.5 else 6.0 }
        val n = Summary.numbers(pts, now - DAY_MS, now, withGmi = true)
        assertEquals(100.0 / 1440, n.coverage, 1e-9)
        assertEquals(5.75, n.meanMmol!!, 1e-9)
        assertEquals(0.10, n.below, 1e-9)
        assertEquals(0.90, n.inRange, 1e-9)
        assertNull(n.gmiPercent)                       // not enough coverage
        assertFalse(n.enough)
    }

    // ── episodes ─────────────────────────────────────────────────────────
    @Test fun aLowCountsFromFifteenMinutes() {
        fun run(lowMin: Int) = (0 until 60).map { now + it * MINUTE_MS to if (it in 10 until 10 + lowMin) 3.4 else 6.0 }
        assertEquals(0, Summary.episodes(run(14)) { it < 3.9 }.size)
        val e = Summary.episodes(run(15)) { it < 3.9 }.single()
        assertEquals(15, e.minutes)
        assertEquals(3.4, e.lowest, 1e-9)
    }

    @Test fun aShortRiseDoesNotSplitALowButAGapDoes() {
        // 20 min low, 5 min back at 4.2, 20 min low ⇒ one episode.
        val dip = (0 until 45).map { now + it * MINUTE_MS to if (it in 20 until 25) 4.2 else 3.2 }
        assertEquals(1, Summary.episodes(dip) { it < 3.9 }.size)
        // 20 min low, 30 min without readings, 20 min low ⇒ two.
        val gap = (0 until 20).map { now + it * MINUTE_MS to 3.2 } + (50 until 70).map { now + it * MINUTE_MS to 3.2 }
        assertEquals(2, Summary.episodes(gap) { it < 3.9 }.size)
    }

    // ── meals and other notes ────────────────────────────────────────────
    @Test fun mealPeakAndBackInRange() {
        val meal = now - 10 * HOUR_MS          // 14:00 UTC = lunch
        // 6.0 until the meal, then +0.1 a minute for 60 min (peak 12.0 after 60 min), then −0.05 a minute.
        val pts = (-60 until 300).map { i ->
            val v = when { i < 0 -> 6.0; i <= 60 -> 6.0 + 0.1 * i; else -> 12.0 - 0.05 * (i - 60) }
            meal + i * MINUTE_MS to v
        }
        val r = Summary.meal(SummaryNote(meal, "Pizza", NoteCategory.MEAL, null), pts, ::hourOfDay)!!
        assertEquals(MealTime.LUNCH, r.time)
        assertEquals(6.0, r.start, 1e-9)
        assertEquals(12.0, r.peak, 1e-9)
        assertEquals(60, r.peakAfterMin)
        assertEquals(100L, r.backMin)          // 12.0 − 0.05 × 40 = 10.0 at minute 100
        // Without enough readings after it, a meal is left out.
        assertNull(Summary.meal(SummaryNote(meal, "x", NoteCategory.MEAL, null), pts.take(100), ::hourOfDay))
    }

    @Test fun bgCheckComparesMeterWithTheSensor() {
        val pts = pairs(now - 2 * MINUTE_MS to 6.4, now + 30 * MINUTE_MS to 9.0)
        val b = Summary.bgCheck(SummaryNote(now, "", NoteCategory.BG_CHECK, 7.0 * MGDL_PER_MMOL), 7.0, pts)!!
        assertEquals(0.6, b.diff, 1e-9)
        assertNull(Summary.bgCheck(SummaryNote(now + 2 * HOUR_MS, "", NoteCategory.BG_CHECK, 1.0), 7.0, pts))
    }

    // ── findings ─────────────────────────────────────────────────────────
    @Test fun findingsStartWithTimeInRangeAndPutLowsFirst() {
        // 14 days: 6.0 all day, but 02:00–02:40 at 3.2 every night (≈ 2.8 % below 3.9); the period before: steady 6.0.
        val pts = series(14) { t -> if (t >= now - 14 * DAY_MS && hourOfDay(t) == 2 && (t / MINUTE_MS) % 60 < 40) 3.2 else 6.0 }
        val d = Summary.compute(pts, emptyList(), now, zone, 14)
        assertEquals(14, d.lows.size)
        val f = SummaryText.findings(d, tz, en)
        assertTrue(f[0].text, f[0].text.startsWith("Time in range (3.9–10.0) 97 % (-3 % vs the 14 days before)"))
        val low = f[1]
        assertEquals(Finding.Kind.NOTE, low.kind)                  // 2.8 % < 4 %, nothing below 3.0
        assertTrue(low.text, low.text.startsWith("14 lows (below 3.9 for 15 min or more), 2.8 % of the time below 3.9"))
        assertTrue(low.text, low.text.endsWith("All started between 00:00 and 03:00."))
        assertTrue(f.any { it.text.startsWith("More lows at night") })
        assertTrue(f.any { it.text.startsWith("Tip: notes with the Meal category") })
    }

    @Test fun findingsWarnAboutFewReadingsAndHandleNone() {
        val few = series(7) { 6.0 }.filterIndexed { i, _ -> i % 2 == 0 }    // half the readings
        val f = SummaryText.findings(Summary.compute(few, emptyList(), now, zone, 7), tz, en)
        assertTrue(f[0].text, f[0].text.startsWith("Only 50 % of the readings"))
        val none = SummaryText.findings(Summary.compute(emptyList(), emptyList(), now, zone, 7), tz, en)
        assertEquals(listOf("No readings in the last 7 days."), none.map { it.text })
    }

    @Test fun mealFindingNamesTheWorstMealTimeAndTheBiggestRise() {
        val base = series(7) { 6.0 }.associateBy { it.epochMillis }.toMutableMap()
        val notes = mutableListOf<SummaryNote>()
        // Three dinners (18:00) rising to 11, 12 and 13; one breakfast (08:00) to 8.
        fun meal(dayBack: Int, hour: Int, peak: Double, text: String) {
            val t = now - dayBack * DAY_MS + hour * HOUR_MS
            for (i in 0..120) {
                val v = if (i <= 60) 6.0 + (peak - 6.0) * i / 60 else peak - (peak - 6.0) * (i - 60) / 60
                base[t + i * MINUTE_MS] = p(t + i * MINUTE_MS, v)
            }
            notes += SummaryNote(t, text, NoteCategory.MEAL, null)
        }
        meal(5, 18, 11.0, "Pasta"); meal(4, 18, 12.0, "Burger"); meal(3, 18, 13.0, "Pizza\nwith cola"); meal(2, 8, 8.0, "Porridge")
        val d = Summary.compute(base.values.toList(), notes, now, zone, 7)
        assertEquals(4, d.meals.size)
        val f = SummaryText.findings(d, tz, en)
        assertTrue(f.joinToString("\n") { it.text }, f.any { it.text.startsWith("After dinner the peak averaged 12.0 (+6.0) after 1 h") })
        assertTrue(f.joinToString("\n") { it.text }, f.any { it.text == "Biggest rise: “Pizza” on Sun 27 Dec, 6.0 → 13.0." })
    }

    // ── share text ───────────────────────────────────────────────────────
    @Test fun shareTextHasTheRequestTheNumbersAndTheNotes() {
        val pts = series(7) { 6.0 }
        val notes = listOf(
            SummaryNote(now - DAY_MS, "Felt shaky\nafter the run", NoteCategory.OTHER, null),
            SummaryNote(now - 20 * DAY_MS, "too old", NoteCategory.OTHER, null),
        )
        val text = SummaryShare.text(Summary.compute(pts, notes, now, zone, 7), tz, en)
        assertTrue(text, text.startsWith("My glucose summary from LinxLogger (a CGM app): the last 7 days (23 Dec – 30 Dec 2026)"))
        assertTrue(text.contains("No medication or insulin dosing advice."))
        assertTrue(text, text.contains("In range 3.9–10.0: 100.0 % | 100.0 %"))
        assertTrue(text, text.contains("Tue 29 Dec 00:00, Other, \"Felt shaky / after the run\", 6.0"))
        assertFalse(text.contains("too old"))
        assertFalse(text.contains(mac))
        assertNotNull(Regex("^12: 6.0, 0 %, 0 %$", RegexOption.MULTILINE).find(text))
    }
}
